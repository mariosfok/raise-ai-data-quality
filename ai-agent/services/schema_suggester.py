"""LLM-assisted maDMP payload_schema suggestion (the /schema/suggest endpoint).

Moves schema suggestion inference out of Spring Boot so Python is the single
service communicating with the local LLM (LM Studio).
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any

from openai import BadRequestError, UnprocessableEntityError

from services.llm_client import _create_completion, apply_prompt_options

logger = logging.getLogger("raise.agent.schema")

# Batch wide datasets so each LLM reply stays safely within max_tokens
SCHEMA_BATCH_SIZE = 10
MAX_SAMPLE_STR_LEN = 80
MAX_SAMPLE_ITEMS = 5
MAX_FALLBACK_INPUT_CHARS = 12000

SCHEMA_SUGGESTION_JSON_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "fields": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "column": {"type": "string"},
                    "type": {"type": "string", "enum": ["string", "integer", "number"]},
                    "format": {"type": ["string", "null"]},
                    "enum": {"type": "array", "items": {"type": "string"}},
                    "minimum": {"type": ["number", "null"]},
                    "maximum": {"type": ["number", "null"]},
                    "pattern": {"type": ["string", "null"]},
                    "required": {"type": "boolean"},
                    "description": {"type": "string"},
                    "rationale": {"type": "string"},
                },
                "required": [
                    "column", "type", "format", "enum",
                    "minimum", "maximum", "pattern",
                    "required", "description", "rationale",
                ],
                "additionalProperties": False,
            },
        }
    },
    "required": ["fields"],
    "additionalProperties": False,
}


def _extract_json_object(raw: str) -> dict[str, Any]:
    text = re.sub(r"<think>.*?</think>", "", (raw or ""), flags=re.DOTALL).strip()
    start, end = text.find("{"), text.rfind("}")
    if start == -1 or end < start:
        raise ValueError("The LLM did not return valid JSON for schema suggestion.")
    parsed = json.loads(text[start:end + 1])
    if not isinstance(parsed, dict) or not isinstance(parsed.get("fields"), list):
        raise ValueError("Schema suggestion JSON must contain a 'fields' array.")
    return parsed


def _truncate_str(value: Any, max_len: int = MAX_SAMPLE_STR_LEN) -> str:
    text = str(value)
    if len(text) > max_len:
        return text[:max_len] + "..."
    return text


def _compact_column_entry(
    col_profile: dict[str, Any],
    col_summary: dict[str, Any] | None,
) -> dict[str, Any]:
    """Keep only compact per-column stats and short sample values for the LLM prompt."""
    entry: dict[str, Any] = {
        "name": col_profile.get("name"),
        "inferredType": col_profile.get("inferredType"),
        "totalRows": col_profile.get("totalRows"),
        "emptyCount": col_profile.get("emptyCount"),
        "distinctCount": col_profile.get("distinctCount"),
        "missingPercentage": col_profile.get("missingPercentage"),
    }
    if col_profile.get("minValue") is not None:
        entry["minValue"] = col_profile["minValue"]
    if col_profile.get("maxValue") is not None:
        entry["maxValue"] = col_profile["maxValue"]

    samples = col_profile.get("sampleValues")
    if isinstance(samples, list) and samples:
        entry["sampleValues"] = [_truncate_str(v) for v in samples[:MAX_SAMPLE_ITEMS]]

    if isinstance(col_summary, dict):
        top_values = col_summary.get("topValues")
        if isinstance(top_values, list) and top_values:
            compact_top = []
            for item in top_values[:MAX_SAMPLE_ITEMS]:
                if isinstance(item, dict):
                    compact_top.append({
                        "value": _truncate_str(item.get("value", "")),
                        "count": item.get("count"),
                    })
                else:
                    compact_top.append(_truncate_str(item))
            entry["topValues"] = compact_top

    return entry


def _suggest_prompt_text(
    title_text: str,
    desc_text: str,
    profile_text: str,
    summary_text: str,
) -> str:
    return (
        "Propose a JSON Schema (maDMP payload_schema) for this CSV dataset.\n\n"
        f"Dataset title: {title_text}\n"
        f"Dataset description: {desc_text}\n"
        f"Column profile: {profile_text}\n"
        f"Most frequent values: {summary_text}\n\n"
        "Rules:\n"
        "- Include every CSV column shown in this prompt.\n"
        "- Preserve exact original column names.\n"
        "- Infer the intended data type from the profile and metadata, not from isolated malformed values.\n"
        "- A measurement column with mostly numeric values remains a number even if one value contains text.\n"
        "- Use integer only for whole-number data.\n"
        "- Use number for decimal measurements.\n"
        "- Do not invent minimum or maximum constraints.\n"
        "- Do not mark fields as required without evidence.\n"
        "- Keep description and rationale concise (one short sentence each).\n"
        "- Explain uncertainty in the rationale."
    )


async def _call_schema_llm(prompt: str) -> dict[str, Any]:
    # Apply /no_think only when enabled in settings (e.g., local Qwen3)
    messages = [{"role": "user", "content": apply_prompt_options(prompt)}]

    try:
        response = await _create_completion(
            messages,
            response_format={
                "type": "json_schema",
                "json_schema": {
                    "name": "schema_suggestion",
                    "strict": True,
                    "schema": SCHEMA_SUGGESTION_JSON_SCHEMA,
                },
            },
        )
    # Fall back to plain-text JSON parsing if the provider rejects json_schema with 400 or 422
    except (BadRequestError, UnprocessableEntityError):
        logger.warning("Structured output not supported for /schema/suggest; using plain text mode.")
        response = await _create_completion(messages)

    raw_content = response.choices[0].message.content or ""
    return _extract_json_object(raw_content)


def _try_parse_json(raw: str) -> Any:
    try:
        return json.loads(raw)
    except (TypeError, json.JSONDecodeError):
        return None


async def suggest_schema(
    *,
    profile_json: str,
    summary_json: str,
    dataset_title: str | None = None,
    dataset_description: str | None = None,
) -> dict[str, Any]:
    title_text = dataset_title.strip() if dataset_title and dataset_title.strip() else "Not provided"
    desc_text = dataset_description.strip() if dataset_description and dataset_description.strip() else "Not provided"

    parsed_profile = _try_parse_json(profile_json)
    columns = parsed_profile.get("columns") if isinstance(parsed_profile, dict) else None

    # Wide-dataset safe path: compact long values and process columns in small batches
    if isinstance(columns, list) and columns:
        parsed_summary = _try_parse_json(summary_json)
        summary_by_col: dict[str, dict[str, Any]] = {}
        if isinstance(parsed_summary, list):
            for item in parsed_summary:
                if isinstance(item, dict):
                    col_name = item.get("column") or item.get("name")
                    if col_name:
                        summary_by_col[str(col_name)] = item

        compact_columns = [
            _compact_column_entry(
                col,
                summary_by_col.get(str(col.get("name", ""))),
            )
            for col in columns
            if isinstance(col, dict)
        ]

        merged_fields: list[dict[str, Any]] = []
        for start in range(0, len(compact_columns), SCHEMA_BATCH_SIZE):
            chunk = compact_columns[start:start + SCHEMA_BATCH_SIZE]
            chunk_profile = json.dumps({"columns": chunk}, ensure_ascii=False)
            prompt = _suggest_prompt_text(title_text, desc_text, chunk_profile, "Included in column profile.")
            try:
                batch_result = await _call_schema_llm(prompt)
                merged_fields.extend(batch_result.get("fields", []))
            except (ValueError, json.JSONDecodeError) as error:
                # Preserve partial results from other batches if one batch returns malformed JSON
                logger.warning(
                    "Schema batch %d-%d failed to parse: %s",
                    start + 1,
                    start + len(chunk),
                    error,
                )

        if not merged_fields:
            raise ValueError("The LLM did not return valid schema fields.")
        return {"fields": merged_fields}

    # Single-call path when no structured columns list is provided (e.g. minimal unit-test inputs)
    safe_profile = _truncate_str(profile_json or "{}", MAX_FALLBACK_INPUT_CHARS)
    safe_summary = _truncate_str(summary_json or "[]", MAX_FALLBACK_INPUT_CHARS)
    prompt = _suggest_prompt_text(title_text, desc_text, safe_profile, safe_summary)
    return await _call_schema_llm(prompt)
