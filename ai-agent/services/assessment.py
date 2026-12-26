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
from openai import BadRequestError, UnprocessableEntityError

from config import settings
from services.llm_client import (
    _create_completion,
    build_context_messages,
    execute_tool_cached,
    run_tool_loop,
    to_limited_json,
)
from services.session_store import DatasetSession
from services.tools.core import MISSING_TOKENS

logger = logging.getLogger("raise.agent.assess")

DIMENSIONS = ["completeness", "validity", "uniqueness", "consistency", "plausibility", "privacy"]
SEVERITIES = ["low", "medium", "high"]
MAX_ROWS_PER_FINDING = 50
MAX_FINDINGS = 40

# Tools whose checks are purely deterministic rules/patterns (as opposed to LLM semantic judgment).
DETERMINISTIC_TOOLS = {
    "assess_data_quality",
    "validate_schema",
    "detect_duplicates",
    "detect_pii",
    "check_fair_metadata",
    "check_temporal_consistency",
}


ASSESS_SYSTEM_PROMPT = """
You are the autonomous Data Quality Agent of the RAISE Suite.
Your job: find the real data quality problems of the dataset and report them with evidence.

RULES:
1. Use only facts returned by the tools. Never invent values, counts or row numbers.
2. Row numbers ("row_index") are 1-based data rows: row 1 is the first row after the CSV header.
3. Classify each problem in exactly one dimension:
   - completeness: missing / empty values
   - validity: values that break a type, format, range, enum or schema rule
   - uniqueness: ONLY exact/near-duplicate full rows (confirmed by detect_duplicates) or duplicate identifier/ID columns (e.g. Id, email). NEVER report repeated numeric measurements (like SepalWidthCm=3.1) or repeated categories (like Species) as uniqueness issues; a uniqueness_ratio < 1.0 on a measurement or category column is completely normal.
   - consistency: the same thing written in different ways (case, separators, units, formats) or contradicting columns (e.g. inverted date ranges such as end_date < start_date)
   - plausibility: values that are technically valid but unrealistic (e.g. extreme outliers like 43 cm in a column whose normal values are 2.9-3.9 cm, or impossible combinations)
   - privacy: personally identifiable information (PII) such as emails, phone numbers, IBANs, IP addresses, or personal identifier columns (GDPR risk)
4. Statistical outliers are plausibility issues only when they look unrealistic, not just because they are extreme. NEVER classify an extreme outlier as a uniqueness issue.
5. Never report the same problem twice with different wording for the same column and dimension.
6. Prefer fewer, well-evidenced findings over many vague ones.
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
        ("detect_pii", {}),
        ("check_fair_metadata", {}),
        ("check_temporal_consistency", {}),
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


def _classify_origin(source_tool: str) -> str:
    """Distinguish findings backed by deterministic tools from AI semantic findings."""
    if source_tool.strip() in DETERMINISTIC_TOOLS:
        return "deterministic_tool"
    return "ai_semantic"


def verify_findings(
    findings: list[Any],
    df: pd.DataFrame,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Check every finding against the real DataFrame, tag origin, and deduplicate.

    Returns (accepted, rejected). Each accepted finding gets a `verification` value:
      - "verified":  the rows exist and their values match the evidence
                     (or are really missing, for completeness findings)
      - "rows_only": the rows exist but the evidence could not be matched
      - "unverified": no usable row numbers were given
    """
    accepted: list[dict[str, Any]] = []
    rejected: list[dict[str, Any]] = []
    seen_exact: set[tuple[str, Any, str]] = set()
    # Track already-accepted row sets per (dimension, column) to catch reworded duplicates
    seen_row_sets: dict[tuple[str, Any], list[set[int]]] = {}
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
            # Verify dataset-level duplicate findings directly against the DataFrame rows
            if dimension == "uniqueness" and len(rows) >= 2:
                subset_df = df.loc[rows].astype("string").fillna("<NA>").apply(lambda s: s.str.strip())
                verification = "verified" if bool(subset_df.duplicated(keep=False).all()) else "rows_only"
            else:
                verification = "rows_only"
        else:
            cells = df.loc[rows, column].tolist()
            if dimension == "completeness":
                ok = all(_is_missing(c) for c in cells)
            elif dimension == "uniqueness":
                # Deterministic guardrail: a column-level uniqueness finding is only valid
                # if at least one reported cell value actually appears more than once in that column.
                col_counts = df[column].astype(str).str.strip().value_counts()
                has_real_duplicate = any(
                    not _is_missing(c) and int(col_counts.get(str(c).strip(), 0)) > 1
                    for c in cells
                )
                if not has_real_duplicate:
                    rejected.append({
                        "finding": item,
                        "reason": (
                            f"Reported uniqueness issue on '{column}', but values in rows {rows} "
                            "are not duplicated in the column."
                        ),
                    })
                    continue
                ok = bool(evidence) and any(_evidence_matches(c, evidence) for c in cells)
            else:
                ok = bool(evidence) and any(_evidence_matches(c, evidence) for c in cells)
            verification = "verified" if ok else "rows_only"

        key = (dimension, column, issue.lower())
        if key in seen_exact:
            rejected.append({
                "finding": item,
                "reason": "Duplicate finding (exact match on dimension, column, and issue).",
            })
            continue

        # Reject reworded duplicates covering overlapping rows for the same (dimension, column)
        row_set = set(rows)
        dim_col_key = (dimension, column)
        if row_set and any(row_set & prev for prev in seen_row_sets.get(dim_col_key, [])):
            rejected.append({
                "finding": item,
                "reason": "Duplicate finding for the same column, dimension, and overlapping rows.",
            })
            continue

        seen_exact.add(key)
        if row_set:
            seen_row_sets.setdefault(dim_col_key, []).append(row_set)

        source_tool = str(item.get("source_tool") or "")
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
            "source_tool": source_tool,
            "origin": _classify_origin(source_tool),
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
    # Fall back to plain-text JSON parsing if the provider rejects json_schema with 400 or 422
    except (BadRequestError, UnprocessableEntityError):
        logger.warning("Structured output not supported by the server; using plain text mode.")
        response = await _create_completion(messages)
    return response.choices[0].message.content or ""


# --------------------------------------------------
# DETERMINISTIC BASELINE FALLBACK SYNTHESIS
# --------------------------------------------------

def _has_overlapping_finding(
    existing: list[Any],
    *,
    dimension: str | set[str],
    rows: list[int],
    columns: set[str] | None = None,
) -> bool:
    """Return True if an LLM finding already covers this dimension (or set of related dimensions), column(s), and rows."""
    # Allow matching across related dimensions (e.g., validity vs consistency for inverted dates)
    allowed_dimensions = {dimension} if isinstance(dimension, str) else set(dimension)
    row_set = set(rows)
    for item in existing:
        if not isinstance(item, dict):
            continue
        if str(item.get("dimension") or "").lower().strip() not in allowed_dimensions:
            continue
        item_col = item.get("column")
        item_col_str = str(item_col).strip() if item_col not in (None, "", "null") else None
        if columns is not None and item_col_str not in columns:
            continue
        raw_rows = item.get("rows") if isinstance(item.get("rows"), list) else []
        item_rows = {int(r) for r in raw_rows if str(r).isdigit()}
        if not row_set or not item_rows or (row_set & item_rows):
            return True
    return False


def extract_baseline_findings(
    baseline: dict[str, Any],
    existing_findings: list[Any],
) -> list[dict[str, Any]]:
    """Convert high-confidence deterministic baseline tool hits into finding dicts.

    Small local LLMs sometimes omit confirmed tool hits when synthesizing many
    issues at once. Appending these deterministic findings *after* LLM findings
    guarantees high recall while letting LLM explanations win when already present.
    """
    extras: list[dict[str, Any]] = []

    # 1. Exact full-row duplicates (detect_duplicates)
    dups = baseline.get("detect_duplicates")
    if isinstance(dups, dict) and dups.get("redundant_duplicate_rows", 0) > 0:
        for grp in dups.get("duplicate_groups_sample") or []:
            rows = [int(r) for r in (grp.get("row_indices") or [])]
            if not rows or _has_overlapping_finding(existing_findings, dimension="uniqueness", rows=rows):
                continue
            sample_vals = grp.get("values") or {}
            first_val = next((str(v) for v in sample_vals.values() if v not in (None, "")), "")
            extras.append({
                "dimension": "uniqueness",
                "column": None,
                "issue": f"Exact duplicate rows detected ({len(rows)} occurrences)",
                "severity": "high",
                "rows": rows,
                "evidence": [first_val] if first_val else [],
                "explanation": (
                    f"Rows {rows} are exact full-row duplicates across all columns."
                ),
                "recommendation": "Review and deduplicate the repeated rows to preserve dataset integrity.",
                "source_tool": "detect_duplicates",
            })

    # 2. Temporal consistency issues (check_temporal_consistency)
    # Map each temporal issue code to related dimensions so fallback never duplicates an LLM hit
    # that was classified under a neighboring dimension (e.g., 'validity' instead of 'consistency').
    temporal_overlap_dims = {
        "inverted_date_range": {"consistency", "validity", "plausibility"},
        "mixed_date_formats": {"consistency", "validity"},
        "implausible_or_future_dates": {"plausibility", "validity", "consistency"},
    }
    temporal = baseline.get("check_temporal_consistency")
    if isinstance(temporal, dict):
        for item in temporal.get("issues") or []:
            col = item.get("column")
            rel_col = item.get("related_column")
            issue_code = item.get("issue")
            overlap_dims = temporal_overlap_dims.get(issue_code)
            if not overlap_dims:
                continue
            rows = [int(r) for r in (item.get("row_indices") or [])]
            examples = [str(e) for e in (item.get("examples") or [])][:5]
            if not col or not rows:
                continue
            col_group = {col} | ({rel_col} if rel_col else set())
            if _has_overlapping_finding(existing_findings, dimension=overlap_dims, rows=rows, columns=col_group):
                continue

            if issue_code == "inverted_date_range":
                extras.append({
                    "dimension": "consistency",
                    "column": col,
                    "issue": f"Inverted date range: {col} occurs before {rel_col}",
                    "severity": "high",
                    "rows": rows,
                    "evidence": examples,
                    "explanation": (
                        f"In row(s) {rows}, '{col}' is earlier than '{rel_col}' "
                        f"(examples: {', '.join(examples)})."
                    ),
                    "recommendation": f"Verify and correct the chronological order of '{rel_col}' and '{col}'.",
                    "source_tool": "check_temporal_consistency",
                })
            elif issue_code == "mixed_date_formats":
                extras.append({
                    "dimension": "consistency",
                    "column": col,
                    "issue": f"Mixed date formats in '{col}'",
                    "severity": "medium",
                    "rows": rows,
                    "evidence": examples,
                    "explanation": f"Column '{col}' contains multiple date formats (examples: {', '.join(examples)}).",
                    "recommendation": "Standardize all dates in this column to ISO 8601 (YYYY-MM-DD).",
                    "source_tool": "check_temporal_consistency",
                })
            elif issue_code == "implausible_or_future_dates":
                extras.append({
                    "dimension": "plausibility",
                    "column": col,
                    "issue": f"Implausible or future dates in '{col}'",
                    "severity": "high",
                    "rows": rows,
                    "evidence": examples,
                    "explanation": f"Column '{col}' has dates outside the plausible year range in row(s) {rows}.",
                    "recommendation": "Inspect and correct the out-of-range dates.",
                    "source_tool": "check_temporal_consistency",
                })

    # 3. Pattern-confirmed PII (detect_pii) — skip loose column-name guesses to avoid false positives
    pii = baseline.get("detect_pii")
    if isinstance(pii, dict) and pii.get("pii_detected"):
        madmp_conflict = bool(pii.get("madmp_compliance_conflict"))
        for item in pii.get("findings") or []:
            if item.get("detection_method") != "pattern":
                continue
            col = item.get("column")
            rows = [int(r) for r in (item.get("row_indices") or [])]
            examples = [str(e) for e in (item.get("examples") or [])][:5]
            pii_type = str(item.get("pii_type") or "PII")
            if not col or not rows:
                continue
            if _has_overlapping_finding(existing_findings, dimension="privacy", rows=rows, columns={col}):
                continue
            conflict_note = (
                " This directly contradicts the maDMP declaration personal_data='no'."
                if madmp_conflict else ""
            )
            extras.append({
                "dimension": "privacy",
                "column": col,
                "issue": f"Personal data ({pii_type}) detected in '{col}'",
                "severity": "high",
                "rows": rows,
                "evidence": examples,
                "explanation": (
                    f"Column '{col}' contains {item.get('count', len(rows))} values matching "
                    f"the '{pii_type}' PII pattern.{conflict_note}"
                ),
                "recommendation": "Remove, mask, or anonymize this column before sharing the dataset.",
                "source_tool": "detect_pii",
            })

    # 4. Missing values & invalid non-numeric/placeholder values (assess_data_quality)
    dq = baseline.get("assess_data_quality")
    dims = dq.get("dimensions") if isinstance(dq, dict) else None
    if isinstance(dims, dict):
        # 4a. Completeness: missing values
        for item in (dims.get("completeness") or {}).get("details") or []:
            col = item.get("column")
            rows = [int(r) for r in (item.get("row_indices") or [])]
            if not col or not rows:
                continue
            if _has_overlapping_finding(existing_findings, dimension="completeness", rows=rows, columns={col}):
                continue
            extras.append({
                "dimension": "completeness",
                "column": col,
                "issue": f"Missing values in '{col}'",
                "severity": "medium",
                "rows": rows,
                "evidence": [""],
                "explanation": (
                    f"Column '{col}' has {item.get('missing_count', len(rows))} missing value(s) "
                    f"({item.get('missing_percentage', 0)}%) in row(s) {rows}."
                ),
                "recommendation": f"Inspect missing entries in '{col}' and decide whether to impute or flag them.",
                "source_tool": "assess_data_quality",
            })

        # 4b. Validity: non-numeric values in numeric columns & suspicious placeholders
        for item in (dims.get("validity") or {}).get("details") or []:
            issue_code = item.get("issue")
            if issue_code not in {"non_numeric_values_in_numeric_column", "suspicious_placeholder_values"}:
                continue
            col = item.get("column")
            rows = [int(r) for r in (item.get("row_indices") or [])]
            raw_examples = item.get("examples") or {}
            examples = list(raw_examples.keys())[:5] if isinstance(raw_examples, dict) else [str(e) for e in raw_examples][:5]
            if not col or not rows:
                continue
            if _has_overlapping_finding(existing_findings, dimension="validity", rows=rows, columns={col}):
                continue
            extras.append({
                "dimension": "validity",
                "column": col,
                "issue": f"Invalid non-numeric or placeholder value(s) in '{col}'",
                "severity": "medium",
                "rows": rows,
                "evidence": examples,
                "explanation": (
                    f"Column '{col}' contains invalid value(s) {examples} in row(s) {rows}."
                ),
                "recommendation": f"Replace placeholder/invalid values in '{col}' with valid data or explicit nulls.",
                "source_tool": "assess_data_quality",
            })

    return extras


# --------------------------------------------------
# MAIN ENTRY
# --------------------------------------------------

def _summarize_baseline_for_prompt(baseline: dict[str, Any], max_total_chars: int) -> str:
    """Compact clean baseline tool outputs to one line and cap total baseline size."""
    clean_summaries: dict[str, str] = {}
    for name, res in baseline.items():
        if not isinstance(res, dict):
            continue
        if name == "detect_duplicates" and res.get("redundant_duplicate_rows") == 0:
            clean_summaries[name] = "OK (0 duplicate rows)."
        elif name == "detect_pii" and res.get("pii_detected") is False:
            clean_summaries[name] = "OK (0 PII columns detected)."
        elif name == "check_temporal_consistency" and res.get("temporal_issues_found") is False:
            clean_summaries[name] = "OK (0 temporal issues)."
        elif name == "validate_schema" and (res.get("valid") is True or res.get("violations_count") == 0):
            clean_summaries[name] = "OK (0 schema violations)."

    clean_blocks = {name: f"### {name}\n{text}" for name, text in clean_summaries.items()}
    clean_chars = sum(len(block) + 2 for block in clean_blocks.values())
    non_clean_count = max(1, len(baseline) - len(clean_blocks))
    remaining_chars = max(1000, max_total_chars - clean_chars)
    per_tool_chars = max(600, remaining_chars // non_clean_count)

    sections: list[str] = []
    for name, result in baseline.items():
        if name in clean_blocks:
            sections.append(clean_blocks[name])
        else:
            sections.append(f"### {name}\n{to_limited_json(result, per_tool_chars)}")

    text = "\n\n".join(sections)
    if len(text) > max_total_chars:
        suffix = "\n... [baseline truncated]"
        text = text[: max(0, max_total_chars - len(suffix))] + suffix
    return text


async def run_assessment(
    session: DatasetSession,
    *,
    dataset_profile: dict[str, Any] | None = None,
) -> dict[str, Any]:
    df = session.dataframe
    schema = session.schema_definition
    trace: list[dict[str, Any]] = []
    started = time.perf_counter()

    # ---- Phase 1: baseline ----
    baseline: dict[str, Any] = {}
    for name, args in baseline_plan(has_schema=schema is not None):
        baseline[name] = await execute_tool_cached(
            name, args, df, schema, session.tool_cache, trace,
            session_metadata=session.metadata,
        )

    # ---- Phase 2: investigation ----
    messages = build_context_messages(
        ASSESS_SYSTEM_PROMPT,
        dataset_profile=dataset_profile,
        schema_definition=schema,
        metadata=session.metadata,
    )
    baseline_text = _summarize_baseline_for_prompt(baseline, settings.max_baseline_chars)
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
        session_metadata=session.metadata,
    )

    # ---- Phase 3: structured report + verification ----
    # Build a fresh compact prompt so raw Phase 2 tool JSONs are not re-sent
    report_messages = build_context_messages(
        ASSESS_SYSTEM_PROMPT,
        dataset_profile=dataset_profile,
        schema_definition=schema,
        metadata=session.metadata,
    )
    report_messages.append({
        "role": "user",
        "content": (
            f"Baseline tool summary:\n\n{baseline_text}\n\n"
            f"Investigation notes from Phase 2:\n\n{notes or '(No extra notes)'}\n\n"
            "Now write the final report as JSON with keys 'summary' and 'findings'. "
            "Each finding: dimension (completeness|validity|uniqueness|consistency|plausibility|privacy), "
            "column (exact column name or null for dataset-level problems), issue (short title), "
            "severity (low|medium|high), rows (1-based row numbers taken from tool results), "
            "evidence (the actual cell values), explanation, recommendation, source_tool. "
            "Write summary, explanation and recommendation in the same language as the metadata "
            "or, if unknown, in English. Output only JSON."
        ),
    })
    raw_report = await request_report(report_messages)

    try:
        report = parse_report(raw_report)
    except (ValueError, json.JSONDecodeError) as error:
        logger.warning("Could not parse the report: %s", error)
        report = {"summary": "", "findings": [], "parse_error": str(error)}

    # Merge LLM findings first, then append any high-confidence deterministic baseline
    # findings that the LLM omitted (e.g., exact duplicates, inverted dates, pattern PII).
    baseline_extras = extract_baseline_findings(baseline, report["findings"])
    combined_findings = list(report["findings"]) + baseline_extras

    findings, rejected = verify_findings(
        combined_findings,
        df,
    )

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
