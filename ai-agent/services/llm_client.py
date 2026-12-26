"""Communication with the local LLM (LM Studio) and the tool-calling loop.

The loop works like this:
  1. Send the conversation + the list of available tools to the LLM.
  2. If the LLM asks for tools, run them in Python and send the results back.
  3. Repeat until the LLM answers with plain text (or the iteration limit is hit).

Every tool execution is recorded in a `tool_trace` list, so Spring Boot / React
can show *how* the agent reached its answer.
"""

from __future__ import annotations

import asyncio
import json
import logging
import re
import time
from typing import Any

import pandas as pd
from openai import AsyncOpenAI

from config import settings
from services.tools import ANALYSIS_TOOLS, execute_analysis_tool

logger = logging.getLogger("raise.agent")

client = AsyncOpenAI(
    base_url=settings.lm_studio_base_url,
    api_key=settings.lm_studio_api_key,
    timeout=settings.llm_timeout_seconds,
    # Use configurable retries so cloud APIs recover smoothly from brief rate limits
    max_retries=settings.llm_max_retries,
)


CHAT_SYSTEM_PROMPT = """
You are the AI Data Analyst for the RAISE Suite.

Your task is to analyze datasets and answer user questions using real data and Python computational tools.

STRICT RULES:
1. Never invent dataset values, counts, percentages, correlations, or quality issues.
2. Always use the Python analysis tools for calculations and verification.
3. You can chain multiple tools sequentially (e.g., overview -> quality assessment -> outlier detection -> row inspection -> cleaning preview) to answer complex questions thoroughly.
4. Distinguish clearly between:
   - Missing values vs. non-numeric/invalid values.
   - Statistical outliers (extreme values) vs. actual data quality errors.
   - Legitimate repeated categorical values vs. unintended duplicate records.
5. Never invent composite quality scores or ratings not returned by the tools.
6. Cleaning suggestions and preview_cleaning_transformation are strictly non-destructive previews: they NEVER modify the stored dataset. Never say that a row has "now been filled/updated"; present them as proposed changes with before/after examples.
7. Distinguish mean (μέση τιμή) from median (διάμεσος) accurately.
8. If a column does not exist or data is insufficient for a method, state that clearly.
9. Base your answer strictly on actual tool outputs and respond in the same language as the user's question.
10. Treat uploaded metadata as contextual information about the dataset, not as observed data.
11. Treat formal schema constraints (types, required fields, ranges, enums, patterns) as authoritative only when explicitly present in the supplied schema/maDMP.
12. Never infer a missing value from a description. A string such as 'Unknown' or 'Flower' is not a missing value unless the dataset's missing-value convention or metadata explicitly defines it as one.
13. When the user asks for exact row numbers or values, retrieve actual rows with query_rows or use row-level evidence returned by a tool. Do not guess from a profile summary.
14. Distinguish metadata descriptions from validation rules. A column description alone does not define an allowed range or enum.
15. Row numbers ("row_index") are 1-based data row numbers: row 1 is the first row after the CSV header.
"""


# --------------------------------------------------
# HELPERS
# --------------------------------------------------

def to_limited_json(value: Any, max_chars: int) -> str:
    """Serialize to JSON and cut it if it is too long for the model context."""
    text = json.dumps(value, ensure_ascii=False, default=str)
    if len(text) > max_chars:
        text = text[:max_chars] + " ... [truncated to protect the model context]"
    return text


def _short_sample(value: Any, max_len: int = 40) -> str:
    """Shorten long cell values so profile summaries never blow up the system prompt."""
    text = str(value)
    if len(text) > max_len:
        return text[:max_len] + "..."
    return text


def _format_profile_summary(profile: dict[str, Any], max_chars: int | None = None) -> str:
    """Format the Spring Boot dataset profile compactly (camelCase keys)."""
    columns = profile.get("columns", [])
    wide_dataset = len(columns) > 20
    lines = [
        f"File: {profile.get('filename', 'unknown')}",
        f"Rows: {profile.get('rowCount', 0)}",
        f"Columns: {profile.get('columnCount', 0)}",
        "Columns:",
    ]
    for col in columns:
        parts = [
            f"- {col.get('name')} ({col.get('inferredType', 'unknown')})",
            f"distinct={col.get('distinctCount')}",
            f"missing={col.get('emptyCount', 0)}",
        ]
        if col.get("minValue") is not None:
            parts.append(f"min={col['minValue']}, max={col.get('maxValue')}, mean={col.get('meanValue')}")
        # Omit inline samples on wide datasets (>20 columns) to preserve context budget
        if not wide_dataset and col.get("sampleValues"):
            parts.append("samples=[" + ", ".join(_short_sample(v, 40) for v in col["sampleValues"][:5]) + "]")
        lines.append(" | ".join(parts))

    if wide_dataset:
        lines.append("Note: Sample values omitted for wide dataset; call profile_columns for column details.")

    text = "\n".join(lines)
    limit = max_chars if max_chars is not None else settings.max_profile_chars
    if len(text) > limit:
        text = text[:limit] + "\n... [profile truncated; use profile_columns for remaining columns]"
    return text


def _message_chars(msg: dict[str, Any]) -> int:
    """Estimate character footprint of a single chat message including tool_calls."""
    total = len(str(msg.get("content") or ""))
    if msg.get("tool_calls"):
        total += len(json.dumps(msg["tool_calls"], default=str))
    return total


def trim_messages_to_budget(messages: list[dict[str, Any]], max_chars: int) -> list[dict[str, Any]]:
    """Keep the message list within `max_chars` without breaking tool-call ordering."""
    result = [dict(m) for m in messages]
    if sum(_message_chars(m) for m in result) <= max_chars:
        return result

    # Pass 1: compact older tool outputs first (keep the newest tool output intact)
    tool_indices = [i for i, m in enumerate(result) if m.get("role") == "tool"]
    compact_candidates = tool_indices[:-1] if len(tool_indices) > 1 else []
    for idx in compact_candidates:
        if sum(_message_chars(m) for m in result) <= max_chars:
            return result
        content = str(result[idx].get("content") or "")
        if len(content) > 400:
            result[idx]["content"] = content[:400] + " ... [compacted to fit context budget]"

    # Pass 2: drop the oldest middle turns, keeping system (index 0) and latest message
    while sum(_message_chars(m) for m in result) > max_chars and len(result) > 2:
        next_msg = result[1]
        if next_msg.get("role") == "assistant" and next_msg.get("tool_calls"):
            # Drop the assistant tool_call together with its immediately following tool outputs
            end = 2
            while end < len(result) - 1 and result[end].get("role") == "tool":
                end += 1
            if end >= len(result):
                break
            del result[1:end]
        else:
            del result[1]

    # Pass 3: last-resort truncation on the longest message content
    if sum(_message_chars(m) for m in result) > max_chars and result:
        suffix = " ... [truncated to fit context budget]"
        overflow = sum(_message_chars(m) for m in result) - max_chars
        non_system = [i for i in range(1, len(result)) if len(str(result[i].get("content") or "")) > 200]
        target_idx = max(
            non_system if non_system else range(len(result)),
            key=lambda i: len(str(result[i].get("content") or "")),
        )
        content = str(result[target_idx].get("content") or "")
        keep = max(0, len(content) - overflow - len(suffix))
        result[target_idx]["content"] = content[:keep] + suffix

    return result


def apply_prompt_options(prompt: str) -> str:
    """Append Qwen3's /no_think directive only when enabled in settings."""
    cleaned = prompt.rstrip()
    # Avoid duplicating the directive if a prompt already ends with it
    if settings.llm_append_no_think and not cleaned.endswith("/no_think"):
        return f"{cleaned}\n\n/no_think"
    return cleaned


def build_context_messages(
    system_prompt: str,
    *,
    dataset_profile: dict[str, Any] | None = None,
    schema_definition: dict[str, Any] | None = None,
    metadata: dict[str, Any] | None = None,
    last_assessment: dict[str, Any] | None = None,
) -> list[dict[str, Any]]:
    """Build a single merged system message with instructions and session context."""
    max_chars = settings.max_context_chars
    # Collect all instructions and context into one list so cloud OpenAI-compatible
    # APIs (such as Gemini) always receive a single leading system message.
    system_sections: list[str] = [system_prompt.strip()]

    if dataset_profile:
        system_sections.append(f"Dataset profile:\n{_format_profile_summary(dataset_profile)}")

    if metadata:
        system_sections.append(
            "Uploaded dataset metadata (descriptive context; not raw observations):\n"
            + to_limited_json(metadata, max_chars)
            + "\n\nUse this metadata to understand the dataset title, purpose, descriptions, "
            "variables, units, provenance, and documented conventions. Do not invent "
            "constraints that are not explicitly stated."
        )

    if schema_definition:
        system_sections.append(
            "A formal schema / maDMP specification is available for this session. "
            "Use validate_schema when the user asks about conformance, expected types, "
            "required fields, ranges, allowed values, or other schema constraints. "
            "The schema is the source of truth for those constraints."
        )

    if last_assessment and last_assessment.get("findings"):
        compact = [
            {k: f.get(k) for k in ("id", "dimension", "column", "issue", "severity", "rows", "verification")}
            for f in last_assessment["findings"]
        ]
        system_sections.append(
            "Findings of the last autonomous assessment of this dataset:\n"
            + to_limited_json(compact, max_chars)
        )

    merged_system_content = apply_prompt_options("\n\n---\n\n".join(system_sections))
    return [{"role": "system", "content": merged_system_content}]


# --------------------------------------------------
# TOOL EXECUTION
# --------------------------------------------------

async def execute_tool_cached(
    name: str,
    arguments: dict[str, Any],
    df: pd.DataFrame,
    session_schema: dict[str, Any] | None,
    cache: dict[str, Any],
    trace: list[dict[str, Any]],
    session_metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Run one tool (or reuse the cached result) and record it in the trace."""
    signature = f"{name}:{json.dumps(arguments, sort_keys=True, default=str)}"
    started = time.perf_counter()

    if signature in cache:
        result = cache[signature]
        status = "cached"
    else:
        # Tools are normal (blocking) pandas code. Running them in a worker thread
        # keeps the FastAPI server responsive while a tool is computing.
        result = await asyncio.to_thread(
            execute_analysis_tool,
            name=name,
            arguments=arguments,
            df=df,
            session_schema=session_schema,
            session_metadata=session_metadata,
        )
        status = "error" if isinstance(result, dict) and "error" in result else "ok"
        if status == "ok":
            cache[signature] = result

    duration_ms = int((time.perf_counter() - started) * 1000)
    trace.append({
        "step": len(trace) + 1,
        "tool": name,
        "arguments": arguments,
        "status": status,
        "duration_ms": duration_ms,
    })
    logger.info("tool=%s status=%s duration_ms=%d", name, status, duration_ms)
    return result


async def _create_completion(messages: list[dict[str, Any]], **extra: Any):
    # Enforce hard context budget before every LLM call to prevent overflow exceptions
    bounded_messages = trim_messages_to_budget(messages, settings.max_total_prompt_chars)
    return await client.chat.completions.create(
        model=settings.lm_studio_model,
        messages=bounded_messages,
        temperature=settings.llm_temperature,
        max_tokens=settings.llm_max_tokens,
        **extra,
    )


# Patterns for internal model tags that must never be shown raw to the user.
_THINK_TAG_RE = re.compile(r"<think>.*?</think>", flags=re.DOTALL | re.IGNORECASE)
_TOOL_CALL_TAG_RE = re.compile(r"<tool_call>.*?(?:</tool_call>|$)", flags=re.DOTALL | re.IGNORECASE)


def _clean_final_answer(text: str) -> str:
    """Strip leaked <think> or raw <tool_call> XML tags from a model reply."""
    cleaned = _THINK_TAG_RE.sub("", text or "")
    cleaned = _TOOL_CALL_TAG_RE.sub("", cleaned)
    return cleaned.strip()


async def _finalize_answer(raw_content: str, messages: list[dict[str, Any]]) -> str:
    """Ensure the user always receives a clean text answer, never raw <tool_call> XML."""
    cleaned = _clean_final_answer(raw_content)
    if cleaned:
        return cleaned

    # The model only emitted raw <tool_call> tags (e.g. an unknown tool or after tool limit).
    # Ask once more WITHOUT tools so it summarizes the evidence already collected.
    logger.warning("Model emitted raw tool_call/empty text; requesting clean plain-text recovery.")
    recovery_messages = [
        *messages,
        {
            "role": "user",
            "content": (
                "Do NOT output <tool_call> tags or attempt to call any more tools. "
                "Write a clear, direct plain-text answer to the user's question using ONLY "
                "the tool results already collected above."
            ),
        },
    ]
    recovery = await _create_completion(recovery_messages)
    recovered_text = _clean_final_answer(recovery.choices[0].message.content or "")
    if recovered_text:
        return recovered_text

    return (
        "I collected the tool results but the model could not format a final explanation. "
        "Please try rephrasing or asking a more specific question."
    )


async def run_tool_loop(
    messages: list[dict[str, Any]],
    df: pd.DataFrame,
    *,
    session_schema: dict[str, Any] | None,
    cache: dict[str, Any],
    trace: list[dict[str, Any]],
    max_iterations: int,
    session_metadata: dict[str, Any] | None = None,
) -> str:
    """Let the LLM call tools until it gives a text answer. Mutates `messages`."""
    called_this_turn: set[str] = set()

    for _ in range(max_iterations):
        response = await _create_completion(messages, tools=ANALYSIS_TOOLS, tool_choice="auto")
        assistant_message = response.choices[0].message

        if not assistant_message.tool_calls:
            return await _finalize_answer(assistant_message.content or "", messages)

        messages.append(assistant_message.model_dump(exclude_none=True))

        for tool_call in assistant_message.tool_calls:
            name = tool_call.function.name
            try:
                arguments = json.loads(tool_call.function.arguments or "{}")
                if not isinstance(arguments, dict):
                    raise ValueError("Tool arguments must be a JSON object.")
            except (json.JSONDecodeError, ValueError) as error:
                result: dict[str, Any] = {"error": f"Invalid tool arguments: {error}"}
            else:
                signature = f"{name}:{json.dumps(arguments, sort_keys=True, default=str)}"
                if signature in called_this_turn:
                    # Small models sometimes loop on the same call; tell them to move on.
                    result = {
                        "note": (
                            f"Tool '{name}' was already called with identical arguments. "
                            "Use the previous result or call a different tool."
                        )
                    }
                else:
                    called_this_turn.add(signature)
                    result = await execute_tool_cached(
                        name, arguments, df, session_schema, cache, trace,
                        session_metadata=session_metadata,
                    )

            messages.append({
                "role": "tool",
                "tool_call_id": tool_call.id,
                "content": to_limited_json(result, settings.max_tool_result_chars),
            })

    # Iteration limit reached: ask for a final answer without tools.
    messages.append({
        "role": "user",
        "content": (
            "Tool limit reached. Do NOT output <tool_call> tags or call any more tools. "
            "Give your final plain-text answer now, using only the tool results above."
        ),
    })
    response = await _create_completion(messages)
    return await _finalize_answer(response.choices[0].message.content or "", messages)


# --------------------------------------------------
# CHAT
# --------------------------------------------------

async def ask_llm(
    question: str,
    *,
    df: pd.DataFrame,
    cache: dict[str, Any],
    dataset_profile: dict[str, Any] | None = None,
    schema_definition: dict[str, Any] | None = None,
    metadata: dict[str, Any] | None = None,
    last_assessment: dict[str, Any] | None = None,
    history: list[dict[str, str]] | None = None,
) -> dict[str, Any]:
    """Answer one user question. Returns the answer and the tool trace."""
    messages = build_context_messages(
        CHAT_SYSTEM_PROMPT,
        dataset_profile=dataset_profile,
        schema_definition=schema_definition,
        metadata=metadata,
        last_assessment=last_assessment,
    )

    # Keep only the most recent messages so the context does not overflow.
    if history:
        messages.extend(history[-settings.max_history_messages:])

    messages.append({"role": "user", "content": question})

    trace: list[dict[str, Any]] = []
    started = time.perf_counter()

    answer = await run_tool_loop(
        messages,
        df,
        session_schema=schema_definition,
        cache=cache,
        trace=trace,
        max_iterations=settings.chat_max_tool_iterations,
        session_metadata=metadata,
    )

    elapsed = round(time.perf_counter() - started, 2)
    logger.info("chat answered in %.2fs with %d tool calls", elapsed, len(trace))
    return {"answer": answer, "tool_trace": trace, "elapsed_seconds": elapsed}
