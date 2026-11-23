
import json
import time

from openai import AsyncOpenAI

from config import settings
from services import analysis_tools


client = AsyncOpenAI(
    base_url=settings.lm_studio_base_url,
    api_key=settings.lm_studio_api_key,
    timeout=90.0,
    max_retries=0
)


# --------------------------------------------------
# FUNCTION CALLING TOOLS
# --------------------------------------------------

ANALYSIS_TOOLS = [
    {
        "type": "function",
        "function": {
            "name": "dataset_overview",
            "description": "Get general information about the dataset, including rows, columns and duplicates.",
            "parameters": {
                "type": "object",
                "properties": {},
                "required": []
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "column_statistics",
            "description": "Calculate numeric statistics for a specific column.",
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string"}
                },
                "required": ["column"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "value_counts",
            "description": "Get the most frequent values in a column.",
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string"}
                },
                "required": ["column"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "column_quality",
            "description": "Check missing values, repeated values and non-numeric values in a column.",
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string"}
                },
                "required": ["column"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "correlation",
            "description": "Calculate correlation between two numeric columns.",
            "parameters": {
                "type": "object",
                "properties": {
                    "column_a": {"type": "string"},
                    "column_b": {"type": "string"}
                },
                "required": ["column_a", "column_b"]
            }
        }
    },
    {
        "type": "function",
        "function": {
            "name": "detect_outliers",
            "description": "Detect statistical outliers in a numeric column using the IQR method.",
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string"}
                },
                "required": ["column"]
            }
        }
    },
    {
    "type": "function",
    "function": {
        "name": "dataset_quality_report",
        "description": (
            "Generate an overall data quality report. "
            "Use this when the user asks for a general "
            "dataset quality assessment or report."
        ),
        "parameters": {
            "type": "object",
            "properties": {},
            "required": []
        }
    }
}
]


def execute_analysis_tool(
    name: str,
    arguments: dict,
    df
) -> dict:

    available_tools = {
    "dataset_overview": analysis_tools.dataset_overview,
    "column_statistics": analysis_tools.column_statistics,
    "value_counts": analysis_tools.value_counts,
    "column_quality": analysis_tools.column_quality,
    "correlation": analysis_tools.correlation,
    "detect_outliers": analysis_tools.detect_outliers,
    "dataset_quality_report": analysis_tools.dataset_quality_report
}

    tool = available_tools.get(name)

    if tool is None:
        return {"error": f"Unknown analysis tool: {name}"}
    print(f"TOOL CALLED: {name}")
    print(f"ARGUMENTS: {arguments}")


    try:
        return tool(df, **arguments)
    

    except Exception as error:
        return {
            "error": str(error)
        }


# --------------------------------------------------
# FORMATTERS
# --------------------------------------------------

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


# --------------------------------------------------
# TOOL EXECUTION LOOP
# --------------------------------------------------

async def run_analysis_tools(messages: list, df) -> str:

    for _ in range(5):

        response = await client.chat.completions.create(
            model=settings.lm_studio_model,
            messages=messages,
            tools=ANALYSIS_TOOLS,
            tool_choice="auto",
            temperature=0.2,
            max_tokens=1000
        )

        assistant_message = response.choices[0].message

        # AI has finished its analysis.
        if not assistant_message.tool_calls:

            return assistant_message.content or ""

        # Add the assistant tool-call message to history.
        messages.append(
            assistant_message.model_dump(exclude_none=True)
        )

        # Execute every requested tool.
        for tool_call in assistant_message.tool_calls:

            tool_name = tool_call.function.name

            try:
                arguments = json.loads(
                    tool_call.function.arguments or "{}"
                )

                if not isinstance(arguments, dict):
                    raise ValueError("Tool arguments must be a JSON object.")

                result = execute_analysis_tool(
                    tool_name,
                    arguments,
                    df
                )

            except (json.JSONDecodeError, ValueError) as error:

                result = {
                    "error": f"Invalid tool arguments: {error}"
                }

            messages.append({
                "role": "tool",
                "tool_call_id": tool_call.id,
                "content": json.dumps(
                    result,
                    ensure_ascii=False,
                    default=str
                )
            })

    # Ask for a final response after the tool-call limit.
    response = await client.chat.completions.create(
        model=settings.lm_studio_model,
        messages=messages,
        temperature=0.2,
        max_tokens=1000
    )

    return response.choices[0].message.content or ""


# --------------------------------------------------
# MAIN LLM FUNCTION
# --------------------------------------------------

async def ask_llm(
    question: str,
    dataset_profile: dict | None = None,
    data_quality_findings: dict | None = None,
    dataset_analysis: dict | None = None,
    history: list[dict[str, str]] | None = None,
    df=None
) -> str:

    system_prompt = """
You are the AI Data Analyst for the RAISE Suite.

Your task is to analyze datasets and answer user questions
using actual data and computational tools.

STRICT RULES:

1. Never invent dataset values or statistics.
2. Use Python analysis tools for calculations.
3. When a question requires a calculation, call the appropriate tool.
4. Never claim that an analysis was performed if no tool was executed.
5. Never invent outliers, correlations or quality issues.
6. Use actual tool results as the source of truth.
7. If a column does not exist, explain that clearly.
8. Distinguish missing values from non-numeric values.
9. Do not use general knowledge to invent dataset information.
10. Previous assistant messages are not evidence.
11. If information is unavailable, explain the limitation.
12. Answer in the same language as the user's question.

You can use multiple tools if a question requires them.

Explain the results clearly and provide useful interpretations.

Keep answers concise and easy to understand.

 /no_think
    """

    messages = [
        {
            "role": "system",
            "content": system_prompt
        }
    ]

    # Dataset profile from Java.
    if dataset_profile is not None:

        profile_context = _format_profile_summary(
            dataset_profile
        )

        messages.append({
            "role": "system",
            "content": f"Dataset profile:\n{profile_context}"
        })

    # Dataset analysis from Pandas.
    if dataset_analysis is not None:

        analysis_context = _format_dataset_analysis(
            dataset_analysis
        )

        messages.append({
            "role": "system",
            "content": (
                "Existing Pandas dataset analysis:\n"
                f"{analysis_context}"
            )
        })

    # Data quality findings from Spring Boot.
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

    # Previous conversation.
    if history:

        messages.extend(history)

    messages.append({
        "role": "user",
        "content": question
    })

    start_time = time.perf_counter()

    # Use tools when the actual dataset is available.
    if df is not None:

        answer = await run_analysis_tools(
            messages,
            df
        )

    else:

        response = await client.chat.completions.create(
            model=settings.lm_studio_model,
            messages=messages,
            temperature=0.2,
            max_tokens=1000
        )

        answer = response.choices[0].message.content or ""

        if response.usage:
            print(f"Prompt tokens: {response.usage.prompt_tokens}")
            print(f"Completion tokens: {response.usage.completion_tokens}")

    elapsed = time.perf_counter() - start_time

    print(f"LLM response time: {elapsed:.2f} seconds")

    return answer
