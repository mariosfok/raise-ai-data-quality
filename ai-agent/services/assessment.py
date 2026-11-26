"""Autonomous data quality assessment (the /assess endpoint).

Three phases:
  1. BASELINE      - always run a fixed set of tools (no LLM decision needed).
                     Small local models are unreliable at choosing tools, so the
                     important checks are never skipped.
  2. INVESTIGATION - the LLM reads the baseline and may call a few more tools
                     (e.g. query_rows, outliers) to collect row-level evidence.
  3. REPORT        - the LLM writes a structured JSON report, then Python
                     VERIFIES every finding against the real data.
"""

from __future__ import annotations

import json
import logging
import re
import time
from typing import Any

import pandas as pd
from openai import BadRequestError

from config import settings
from services.llm_client import (
    EventCallback,
    _create_completion,
    build_context_messages,
    execute_tool_cached,
    run_tool_loop,
    to_limited_json,
)
from services.session_store import DatasetSession
from services.tools.core import MISSING_TOKENS

logger = logging.getLogger("raise.agent.assess")

DIMENSIONS = ["completeness", "validity", "uniqueness", "consistency", "plausibility"]
SEVERITIES = ["low", "medium", "high"]
MAX_ROWS_PER_FINDING = 50
MAX_FINDINGS = 40


ASSESS_SYSTEM_PROMPT = """
You are the autonomous Data Quality Agent of the RAISE Suite.
Your job: find the real data quality problems of the dataset and report them with evidence.

RULES:
1. Use only facts returned by the tools. Never invent values, counts or row numbers.
2. Row numbers ("row_index") are 1-based data rows: row 1 is the first row after the CSV header.
3. Classify each problem in exactly one dimension:
   - completeness: missing / empty values
   - validity: values that break a type, format, range, enum or schema rule
   - uniqueness: duplicate records or duplicate identifiers
   - consistency: the same thing written in different ways (case, separators, units, formats) or contradicting columns
   - plausibility: values that are technically valid but unrealistic (extreme outliers, impossible combinations)
4. Statistical outliers are plausibility issues only when they look unrealistic, not just because they are extreme.
5. Spring Boot rule-based findings are hints. Include them only if the tool results confirm them.
6. Prefer fewer, well-evidenced findings over many vague ones.

/no_think
"""


REPORT_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "summary": {"type": "string"},
        "findings": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "dimension": {"type": "string", "enum": DIMENSIONS},
                    "column": {"type": ["string", "null"]},
                    "issue": {"type": "string"},
                    "severity": {"type": "string", "enum": SEVERITIES},
                    "rows": {"type": "array", "items": {"type": "integer"}},
                    "evidence": {"type": "array", "items": {"type": "string"}},
                    "explanation": {"type": "string"},
                    "recommendation": {"type": "string"},
                    "source_tool": {"type": "string"},
                },
                "required": ["dimension", "column", "issue", "severity", "rows", "evidence", "explanation"],
            },
        },
    },
    "required": ["summary", "findings"],
}


def baseline_plan(has_schema: bool) -> list[tuple[str, dict[str, Any]]]:
    plan: list[tuple[str, dict[str, Any]]] = [
        ("dataset_overview", {}),
        ("assess_data_quality", {}),
        ("detect_duplicates", {}),
        ("detect_suspicious_relationships", {}),
    ]
    if has_schema:
        plan.append(("validate_schema", {}))
    return plan


# --------------------------------------------------
# PHASE 3 helpers: parse + verify the LLM report
# --------------------------------------------------

def parse_report(raw: str) -> dict[str, Any]:
    """Read the JSON report. Tolerates text around the JSON (fallback mode)."""
    raw = (raw or "").strip()
    # Some models still wrap output in <think>...</think> or ```json fences.
    raw = re.sub(r"<think>.*?</think>", "", raw, flags=re.DOTALL).strip()
    start, end = raw.find("{"), raw.rfind("}")
    if start == -1 or end < start:
        raise ValueError("The model did not return a JSON report.")
    data = json.loads(raw[start:end + 1])
    if not isinstance(data, dict):
        raise ValueError("The report must be a JSON object.")
    findings = data.get("findings")
    data["findings"] = findings if isinstance(findings, list) else []
    data["summary"] = str(data.get("summary") or "")
    return data


def _is_missing(value: Any) -> bool:
    if value is None or (isinstance(value, float) and pd.isna(value)):
        return True
    return str(value).strip().lower() in MISSING_TOKENS


def _evidence_matches(cell: Any, evidence: list[str]) -> bool:
    cell_text = "" if cell is None else str(cell).strip()
    for item in evidence:
        ev = str(item).strip()
        if not ev:
            continue
        if cell_text and (cell_text == ev or cell_text in ev or ev in cell_text):
            return True
    return False


def verify_findings(
    findings: list[Any],
    df: pd.DataFrame,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Check every finding against the real DataFrame.

    Returns (accepted, rejected). Each accepted finding gets a `verification` value:
      - "verified":  the rows exist and their values match the evidence
                     (or are really missing, for completeness findings)
      - "rows_only": the rows exist but the evidence could not be matched
      - "unverified": no usable row numbers were given
    """
    accepted: list[dict[str, Any]] = []
    rejected: list[dict[str, Any]] = []
    seen: set[tuple[str, Any, str]] = set()
    valid_rows = set(int(i) for i in df.index)

    for item in findings:
        if not isinstance(item, dict):
            continue

        column = item.get("column")
        column = str(column) if column not in (None, "", "null") else None
        issue = str(item.get("issue") or "").strip()

        if column is not None and column not in df.columns:
            rejected.append({"finding": item, "reason": f"Column '{column}' does not exist."})
            continue
        if not issue:
            rejected.append({"finding": item, "reason": "Empty issue description."})
            continue

        dimension = str(item.get("dimension") or "").lower()
        if dimension not in DIMENSIONS:
            dimension = "plausibility"
        severity = str(item.get("severity") or "").lower()
        if severity not in SEVERITIES:
            severity = "medium"

        raw_rows = item.get("rows") if isinstance(item.get("rows"), list) else []
        rows: list[int] = []
        invalid_rows = 0
        for r in raw_rows:
            try:
                r_int = int(r)
            except (TypeError, ValueError):
                invalid_rows += 1
                continue
            if r_int in valid_rows:
                if r_int not in rows:
                    rows.append(r_int)
            else:
                invalid_rows += 1
        rows = rows[:MAX_ROWS_PER_FINDING]

        evidence = [str(e) for e in item.get("evidence", []) if str(e).strip()][:10] \
            if isinstance(item.get("evidence"), list) else []

        if not rows:
            verification = "unverified"
        elif column is None:
            verification = "rows_only"
        else:
            cells = df.loc[rows, column].tolist()
            if dimension == "completeness":
                ok = all(_is_missing(c) for c in cells)
            else:
                ok = bool(evidence) and any(_evidence_matches(c, evidence) for c in cells)
            verification = "verified" if ok else "rows_only"

        key = (dimension, column, issue.lower())
        if key in seen:
            continue
        seen.add(key)

        finding = {
            "id": f"F{len(accepted) + 1}",
            "dimension": dimension,
            "column": column,
            "issue": issue,
            "severity": severity,
            "rows": rows,
            "evidence": evidence,
            "explanation": str(item.get("explanation") or ""),
            "recommendation": str(item.get("recommendation") or ""),
            "source_tool": str(item.get("source_tool") or ""),
            "verification": verification,
        }
        if invalid_rows:
            finding["ignored_invalid_rows"] = invalid_rows
        accepted.append(finding)

        if len(accepted) >= MAX_FINDINGS:
            break

    return accepted, rejected


# --------------------------------------------------
# PHASE 3: ask for the structured report
# --------------------------------------------------

async def request_report(messages: list[dict[str, Any]]) -> str:
    """Ask the LLM for the JSON report. Uses LM Studio's JSON-schema mode when
    available, otherwise falls back to plain text and parses the JSON from it."""
    try:
        response = await _create_completion(
            messages,
            response_format={
                "type": "json_schema",
                "json_schema": {"name": "dq_report", "strict": True, "schema": REPORT_JSON_SCHEMA},
            },
        )
    except BadRequestError:
        logger.warning("Structured output not supported by the server; using plain text mode.")
        response = await _create_completion(messages)
    return response.choices[0].message.content or ""


# --------------------------------------------------
# MAIN ENTRY
# --------------------------------------------------

async def run_assessment(
    session: DatasetSession,
    *,
    dataset_profile: dict[str, Any] | None = None,
    data_quality_findings: dict[str, Any] | None = None,
    on_event: EventCallback | None = None,
) -> dict[str, Any]:
    async def emit(event_name: str, payload: dict[str, Any]) -> None:
        if on_event is not None:
            await on_event(event_name, payload)

    df = session.dataframe
    schema = session.schema_definition
    trace: list[dict[str, Any]] = []
    started = time.perf_counter()

    # ---- Phase 1: baseline ----
    await emit("phase", {"phase": "baseline", "message": "Running baseline data quality checks..."})
    baseline: dict[str, Any] = {}
    for name, args in baseline_plan(has_schema=schema is not None):
        baseline[name] = await execute_tool_cached(
            name, args, df, schema, session.tool_cache, trace, on_event=on_event
        )

    # ---- Phase 2: investigation ----
    await emit("phase", {"phase": "investigation", "message": "AI Agent is investigating anomalies..."})
    messages = build_context_messages(
        ASSESS_SYSTEM_PROMPT,
        dataset_profile=dataset_profile,
        data_quality_findings=data_quality_findings,
        schema_definition=schema,
        metadata=session.metadata,
    )
    per_tool_chars = max(2000, settings.max_tool_result_chars // max(1, len(baseline)))
    baseline_text = "\n\n".join(
        f"### {name}\n{to_limited_json(result, per_tool_chars)}" for name, result in baseline.items()
    )
    messages.append({
        "role": "user",
        "content": (
            "Baseline tool results for this dataset:\n\n"
            f"{baseline_text}\n\n"
            "Investigate the most important problems. Call tools (for example query_rows, "
            "detect_numeric_outliers, detect_categorical_and_pattern_anomalies) to collect "
            "row numbers and values as evidence. When you have enough evidence, write short "
            "notes listing each problem with its column, rows and values."
        ),
    })
    notes = await run_tool_loop(
        messages,
        df,
        session_schema=schema,
        cache=session.tool_cache,
        trace=trace,
        max_iterations=settings.assess_max_tool_iterations,
        on_event=on_event,
    )

    # ---- Phase 3: structured report + verification ----
    await emit("phase", {"phase": "report", "message": "Generating structured JSON report..."})
    messages.append({"role": "assistant", "content": notes})
    messages.append({
        "role": "user",
        "content": (
            "Now write the final report as JSON with keys 'summary' and 'findings'. "
            "Each finding: dimension (completeness|validity|uniqueness|consistency|plausibility), "
            "column (exact column name or null for dataset-level problems), issue (short title), "
            "severity (low|medium|high), rows (1-based row numbers taken from tool results), "
            "evidence (the actual cell values), explanation, recommendation, source_tool. "
            "Write summary, explanation and recommendation in the same language as the metadata "
            "or, if unknown, in English. Output only JSON."
        ),
    })
    raw_report = await request_report(messages)

    await emit("phase", {"phase": "verifying", "message": "Verifying findings against CSV rows..."})
    try:
        report = parse_report(raw_report)
    except (ValueError, json.JSONDecodeError) as error:
        logger.warning("Could not parse the report: %s", error)
        report = {"summary": "", "findings": [], "parse_error": str(error)}

    findings, rejected = verify_findings(report["findings"], df)

    counts = {d: 0 for d in DIMENSIONS}
    for f in findings:
        counts[f["dimension"]] += 1

    result = {
        "session_id": session.session_id,
        "filename": session.filename,
        "row_count": len(df),
        "summary": report.get("summary", ""),
        "findings": findings,
        "rejected_findings": rejected,
        "findings_per_dimension": counts,
        "verification_counts": {
            v: sum(1 for f in findings if f["verification"] == v)
            for v in ("verified", "rows_only", "unverified")
        },
        "tool_trace": trace,
        "elapsed_seconds": round(time.perf_counter() - started, 2),
    }
    if "parse_error" in report:
        result["parse_error"] = report["parse_error"]

    session.last_assessment = result
    logger.info(
        "assessment done: %d findings (%d rejected) in %.2fs",
        len(findings), len(rejected), result["elapsed_seconds"],
    )
    return result
