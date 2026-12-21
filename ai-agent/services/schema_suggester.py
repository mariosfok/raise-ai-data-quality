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


async def suggest_schema(
    *,
    profile_json: str,
    summary_json: str,
    dataset_title: str | None = None,
    dataset_description: str | None = None,
) -> dict[str, Any]:
    title_text = dataset_title.strip() if dataset_title and dataset_title.strip() else "Not provided"
    desc_text = dataset_description.strip() if dataset_description and dataset_description.strip() else "Not provided"

    prompt = (
        "Propose a JSON Schema (maDMP payload_schema) for this CSV dataset.\n\n"
        f"Dataset title: {title_text}\n"
        f"Dataset description: {desc_text}\n"
        f"Column profile: {profile_json}\n"
        f"Most frequent values: {summary_json}\n\n"
        "Rules:\n"
        "- Include every CSV column.\n"
        "- Preserve exact original column names.\n"
        "- Infer the intended data type from the profile and metadata, not from isolated malformed values.\n"
        "- A measurement column with mostly numeric values remains a number even if one value contains text.\n"
        "- Use integer only for whole-number data.\n"
        "- Use number for decimal measurements.\n"
        "- Do not invent minimum or maximum constraints.\n"
        "- Do not mark fields as required without evidence.\n"
        "- Explain uncertainty in the rationale."
    )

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
