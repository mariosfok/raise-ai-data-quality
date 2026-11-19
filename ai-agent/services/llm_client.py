
import json
import time

from openai import AsyncOpenAI

from config import settings


client = AsyncOpenAI(
    base_url=settings.lm_studio_base_url,
    api_key=settings.lm_studio_api_key,
    timeout=90.0,
    max_retries=0
)


async def ask_llm(
    question: str,
    dataset_profile: dict | None = None,
    history: list[dict[str, str]] | None = None
) -> str:

    system_prompt = """
    You are the AI Data Analyst for the RAISE Suite.
    Answer questions about the user's dataset using ONLY the provided dataset profile.

    Rules:
    - First, list the relevant metric for each column in one compact bullet list so the numbers are visible.
    - Then, state the final answer and brief explanation in 1–2 sentences.
    - If multiple columns tie for the highest or lowest value, name ALL of them.
    - Never contradict the numbers you just listed, and never self-correct mid-response.
    - If information is missing from the profile, say so directly.
     /no_think
    """



    messages = [
        {
            "role": "system",
            "content": system_prompt
        }
    ]

    if dataset_profile is not None:
        profile_context = _format_profile_summary(dataset_profile)

        messages.append({
            "role": "system",
            "content": f"Dataset profile (factual context):\n{profile_context}"
        })

    if history:
        messages.extend(history)

    messages.append({
        "role": "user",
        "content": question
    })

    print(f"Sending request to LM Studio...")
    print(f"Messages: {len(messages)}")
    print(f"Profile size: {len(json.dumps(dataset_profile or {}))} characters")

    start_time = time.perf_counter()

    response = await client.chat.completions.create(
        model=settings.lm_studio_model,
        messages=messages,
        temperature=0.2,
        max_tokens=1000
    )

    elapsed = time.perf_counter() - start_time

    print(f"LLM response time: {elapsed:.2f} seconds")

    if response.usage:
        print(f"Prompt tokens: {response.usage.prompt_tokens}")
        print(f"Completion tokens: {response.usage.completion_tokens}")

    return response.choices[0].message.content or ""

def _format_profile_summary(profile: dict) -> str:
    lines = [
        f"File: {profile.get('filename', 'unknown')} "
        f"({profile.get('rowCount', 0)} rows, {profile.get('columnCount', 0)} columns, "
        f"malformed rows: {profile.get('malformedRowCount', 0)})",
        "Columns:"
    ]

    for col in profile.get("columns", []):
        parts = [
            f"- {col.get('name')} ({col.get('inferredType', 'unknown')})",
            f"distinct={col.get('distinctCount')}",
            f"missing={col.get('emptyCount', 0)} ({col.get('missingPercentage', 0)}%)",
        ]

        if col.get("minValue") is not None:
            parts.append(f"min={col['minValue']}, max={col['maxValue']}, mean={round(col.get('meanValue', 0), 2)}")

        if col.get("sampleValues"):
            samples = ", ".join(str(v) for v in col["sampleValues"][:5])
            parts.append(f"samples=[{samples}]")

        lines.append(" | ".join(parts))

    return "\n".join(lines)