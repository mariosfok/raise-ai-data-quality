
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


def _format_findings_summary(findings: dict) -> str:
    return json.dumps(
        findings,
        ensure_ascii=False,
        indent=2,
        default=str
    )


def _format_profile_summary(profile: dict) -> str:

    lines = [
        f"File: {profile.get('filename', 'unknown')}",
        f"Rows: {profile.get('rowCount', 0)}",
        f"Columns: {profile.get('columnCount', 0)}",
        "Columns:"
    ]

    for col in profile.get("columns", []):

        parts = [
            f"- {col.get('name')} ({col.get('inferredType', 'unknown')})",
            f"distinct={col.get('distinctCount')}",
            f"missing={col.get('emptyCount', 0)}"
        ]

        if col.get("minValue") is not None:
            parts.append(
                f"min={col['minValue']}, "
                f"max={col['maxValue']}, "
                f"mean={col.get('meanValue')}"
            )

        if col.get("sampleValues"):
            samples = ", ".join(
                str(value)
                for value in col["sampleValues"][:5]
            )
            parts.append(f"samples=[{samples}]")

        lines.append(" | ".join(parts))

    return "\n".join(lines)


def _format_dataset_analysis(analysis: dict) -> str:
    return json.dumps(
        analysis,
        ensure_ascii=False,
        indent=2,
        default=str
    )


async def ask_llm(
    question: str,
    dataset_profile: dict | None = None,
    data_quality_findings: dict | None = None,
    dataset_analysis: dict | None = None,
    history: list[dict[str, str]] | None = None
) -> str:

    system_prompt = """
    You are the AI Data Analyst for the RAISE Suite.

Your task is to explain dataset information and detected data quality issues.

STRICT RULES:

1. The Pandas dataset analysis is the primary source of truth.
2. Never invent values, statistics, anomalies or data quality issues.
3. Only report mixed data types when the analysis explicitly contains
   non_numeric_values for that column.
4. A numeric value is NOT an invalid value just because it looks unusual.
5. Do not call values outliers unless an explicit outlier detection
   result is provided.
6. Do not use general knowledge about the Iris dataset to judge values.
7. Do not describe sample values as errors unless the analysis
   explicitly identifies them as invalid.
8. Report missing values using the actual missing_count.
9. Do not confuse numeric values with text values.
10. If a problem cannot be confirmed from the supplied analysis,
    clearly say that it has not been verified.
11. Never treat previous assistant messages as evidence.
12. Answer in the same language as the user's question.

When asked about data quality problems:
- List only confirmed issues.
- Mention the column and actual evidence.
- Separate confirmed issues from possible concerns.
- If no issues are confirmed, say so.

Keep answers concise and easy to understand.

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
            "content": f"Dataset profile:\n{profile_context}"
        })

    if dataset_analysis is not None:
        analysis_context = _format_dataset_analysis(dataset_analysis)

        messages.append({
            "role": "system",
            "content": (
                "Actual dataset analysis calculated using Pandas:\n"
                f"{analysis_context}"
            )
        })

    if data_quality_findings is not None:
        findings_context = _format_findings_summary(
            data_quality_findings
        )

        messages.append({
            "role": "system",
            "content": (
                "Data Quality findings detected by Spring Boot:\n"
                f"{findings_context}"
            )
        })

    if history:
        messages.extend(history)

    messages.append({
        "role": "user",
        "content": question
    })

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
