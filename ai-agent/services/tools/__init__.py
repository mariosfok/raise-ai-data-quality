from __future__ import annotations

from typing import Any, Callable

import pandas as pd

from . import anomalies, cleaning, fair, privacy, profiling, quality, statistics, support, temporal
from .core import to_json_safe

# --------------------------------------------------
# OPENAI-COMPATIBLE FUNCTION CALLING DEFINITIONS
# --------------------------------------------------

ANALYSIS_TOOLS: list[dict[str, Any]] = [
    # --- Category A: Dataset Profiling ---
    {
        "type": "function",
        "function": {
            "name": "dataset_overview",
            "description": (
                "Get high-level overview of the dataset: row count, column count, total missing cells, "
                "complete rows, exact duplicate rows, and inferred type of each column."
            ),
            "parameters": {
                "type": "object",
                "properties": {},
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "profile_columns",
            "description": (
                "Get detailed profiling for all or selected columns (up to first 60 columns when omitted), "
                "including inferred semantic type, missing count, distinct count, sample values, top values, "
                "and basic summary statistics."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional list of column names to profile. Omit to profile up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_value_distribution",
            "description": (
                "Get the frequency distribution of values in a column (top frequent values for categorical "
                "columns, and both top values and histogram bins for numeric columns)."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string", "description": "Name of the column."},
                    "top_n": {"type": "integer", "description": "Number of top frequent values (default 15)."},
                    "bins": {"type": "integer", "description": "Number of histogram bins for numeric columns (default 10)."},
                },
                "required": ["column"],
            },
        },
    },
    # --- Category B: Data Quality Analysis ---
    {
        "type": "function",
        "function": {
            "name": "assess_data_quality",
            "description": (
                "Perform comprehensive data quality assessment across Completeness, Uniqueness, Validity, "
                "and Consistency (missing values, mixed types, placeholder tokens, whitespace, casing, "
                "date/decimal formatting inconsistencies) without inventing arbitrary quality scores."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional subset of columns to assess. Omit to assess up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "detect_duplicates",
            "description": (
                "Detect exact or normalized duplicate rows across all columns of the dataset or a specific subset of key columns."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "subset": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional key columns to check duplicates on. Omit to check full-row duplicates across all columns.",
                    },
                    "case_insensitive": {
                        "type": "boolean",
                        "description": "Ignore letter casing when comparing strings (default false).",
                    },
                    "trim_whitespace": {
                        "type": "boolean",
                        "description": "Trim leading/trailing whitespace before comparing (default true).",
                    },
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "validate_schema",
            "description": (
                "Validate the dataset against the active session's uploaded formal schema, JSON Schema, "
                "Frictionless Table Schema, or RDA/RAISE maDMP specification including payload_schema "
                "(checking required vs optional columns, unexpected columns policy, types, min/max bounds, "
                "enums, regex, uniqueness)."
            ),
            # No nested untyped 'object' parameter here: strict OpenAI-compatible APIs
            # (like Gemini) reject object schemas without explicit 'properties', and the
            # backend always injects the active session_schema automatically.
            "parameters": {
                "type": "object",
                "properties": {},
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "detect_pii",
            "description": (
                "Scan columns for potential Personally Identifiable Information (PII / GDPR risk), "
                "including emails, phone numbers, IBANs, IPv4 addresses, and personal identifier column names."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional list of columns to scan. Omit to scan up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "check_fair_metadata",
            "description": (
                "Check FAIR metadata completeness (title, description, keywords, license, contact/creator, units) "
                "and verify that CSV columns match the columns documented in the uploaded metadata and maDMP schema."
            ),
            "parameters": {
                "type": "object",
                "properties": {},
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "check_temporal_consistency",
            "description": (
                "Check date and timestamp columns for mixed date formats, implausible or far-future years, "
                "and inverted date ranges across start/end column pairs (e.g. end_date < start_date)."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional list of columns to check. Omit to scan up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    # --- Category C: Statistical Analysis ---
    {
        "type": "function",
        "function": {
            "name": "compute_statistics",
            "description": (
                "Compute descriptive statistics (mean, median, mode, std, variance, min, max, "
                "quantiles p05/p25/p50/p75/p95, IQR, skewness, kurtosis) for numeric columns."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional numeric columns to analyze. Omit to scan up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "analyze_correlations",
            "description": (
                "Calculate pairwise Pearson or Spearman correlations between numeric columns and identify "
                "strong or notable linear/monotonic relationships."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional numeric columns to include. Omit to scan up to the first 60 columns.",
                    },
                    "method": {
                        "type": "string",
                        "enum": ["pearson", "spearman"],
                        "description": "Correlation method (default 'pearson').",
                    },
                    "min_abs_corr": {
                        "type": "number",
                        "description": "Minimum absolute correlation threshold for notable pairs (default 0.3).",
                    },
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "grouped_statistics",
            "description": (
                "Compute grouped statistics (count, missing count, mean, median, std, min, max) of a target "
                "column grouped by categories in another column."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "group_by": {"type": "string", "description": "Categorical column to group rows by."},
                    "target_column": {"type": "string", "description": "Column to aggregate within each group."},
                    "top_n": {"type": "integer", "description": "Maximum number of groups to return (default 20)."},
                },
                "required": ["group_by", "target_column"],
            },
        },
    },
    # --- Category D: Anomaly Detection ---
    {
        "type": "function",
        "function": {
            "name": "detect_numeric_outliers",
            "description": (
                "Detect statistical outliers in a single numeric column using IQR, Z-score, or Modified Z-score (MAD)."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string", "description": "Numeric column name."},
                    "method": {
                        "type": "string",
                        "enum": ["iqr", "zscore", "modified_zscore"],
                        "description": "Outlier detection method (default 'iqr').",
                    },
                    "threshold": {
                        "type": "number",
                        "description": "Optional threshold (default 1.5 for IQR, 3.0 for Z-score, 3.5 for Modified Z-score).",
                    },
                },
                "required": ["column"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "detect_multivariate_anomalies",
            "description": (
                "Detect multivariate anomalies across multiple numeric columns simultaneously using Isolation Forest."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional numeric columns to include. Omit to scan up to the first 60 columns.",
                    },
                    "contamination": {
                        "type": "number",
                        "description": "Expected proportion of anomalies between 0.005 and 0.5 (default 0.05).",
                    },
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "detect_categorical_and_pattern_anomalies",
            "description": (
                "Detect rare categorical values, potential spelling typos near frequent categories, and "
                "structural format/pattern anomalies in a column."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string", "description": "Column name to inspect."},
                    "rarity_threshold": {
                        "type": "number",
                        "description": "Relative frequency threshold below which values are rare (default 0.02).",
                    },
                },
                "required": ["column"],
            },
        },
    },
    # --- Category E: Data Cleaning Assistance ---
    {
        "type": "function",
        "function": {
            "name": "suggest_cleaning_actions",
            "description": (
                "Analyze quality issues and suggest non-destructive data cleaning actions (whitespace trimming, "
                "casing standardization, decimal normalization, missing value strategies, typo fixes) with "
                "concrete before/after examples."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "columns": {
                        "type": "array",
                        "items": {"type": "string"},
                        "description": "Optional subset of columns. Omit to inspect up to the first 60 columns.",
                    }
                },
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "preview_cleaning_transformation",
            "description": (
                "Simulate a non-destructive cleaning operation on a column and preview exact before/after "
                "row changes without modifying the dataset."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string", "description": "Target column name."},
                    "operation": {
                        "type": "string",
                        "enum": [
                            "trim_whitespace",
                            "lowercase",
                            "uppercase",
                            "titlecase",
                            "normalize_comma_decimal",
                            "coerce_numeric",
                            "fill_missing_median",
                            "fill_missing_mean",
                            "fill_missing_mode",
                            "fill_missing_constant",
                            "replace_placeholders_with_null",
                        ],
                        "description": "Cleaning transformation to preview.",
                    },
                    "replacement_value": {
                        "type": "string",
                        "description": "Constant fill value when operation is 'fill_missing_constant'.",
                    },
                },
                "required": ["column", "operation"],
            },
        },
    },
    # --- Category F: Analysis Support ---
    {
        "type": "function",
        "function": {
            "name": "compare_columns",
            "description": (
                "Compare two columns across data types, missingness alignment, shared value overlap, "
                "correlation, and numeric/chronological ordering (e.g., whether column_a <= column_b)."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column_a": {"type": "string", "description": "First column name."},
                    "column_b": {"type": "string", "description": "Second column name."},
                },
                "required": ["column_a", "column_b"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "detect_suspicious_relationships",
            "description": (
                "Scan column pairs to identify suspicious cross-column relationships, logical ordering "
                "exceptions, functional dependency conflicts, redundant columns, and identical missingness "
                "patterns with row-level evidence and confidence levels."
            ),
            "parameters": {
                "type": "object",
                "properties": {},
                "required": [],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "query_rows",
            "description": (
                "Inspect specific rows matching a filter condition on a column to gather concrete row-level evidence."
            ),
            "parameters": {
                "type": "object",
                "properties": {
                    "column": {"type": "string", "description": "Column name to filter on."},
                    "condition": {
                        "type": "string",
                        "enum": [
                            "is_missing",
                            "not_missing",
                            "equals",
                            "not_equals",
                            "contains",
                            "greater_than",
                            "less_than",
                            "is_non_numeric",
                        ],
                        "description": "Filter condition.",
                    },
                    "value": {
                        "type": "string",
                        "description": "Comparison value (required for equals, not_equals, contains, greater_than, less_than).",
                    },
                },
                "required": ["column", "condition"],
            },
        },
    },
]

TOOL_REGISTRY: dict[str, Callable[..., dict[str, Any]]] = {
    # A. Profiling
    "dataset_overview": profiling.dataset_overview,
    "profile_columns": profiling.profile_columns,
    "get_value_distribution": profiling.get_value_distribution,
    # B. Data Quality, Privacy & FAIR
    "assess_data_quality": quality.assess_data_quality,
    "detect_duplicates": quality.detect_duplicates,
    "validate_schema": quality.validate_schema,
    "detect_pii": privacy.detect_pii,
    "check_fair_metadata": fair.check_fair_metadata,
    "check_temporal_consistency": temporal.check_temporal_consistency,
    # C. Statistical Analysis
    "compute_statistics": statistics.compute_statistics,
    "analyze_correlations": statistics.analyze_correlations,
    "grouped_statistics": statistics.grouped_statistics,
    # D. Anomaly Detection
    "detect_numeric_outliers": anomalies.detect_numeric_outliers,
    "detect_multivariate_anomalies": anomalies.detect_multivariate_anomalies,
    "detect_categorical_and_pattern_anomalies": anomalies.detect_categorical_and_pattern_anomalies,
    # E. Data Cleaning Assistance
    "suggest_cleaning_actions": cleaning.suggest_cleaning_actions,
    "preview_cleaning_transformation": cleaning.preview_cleaning_transformation,
    # F. Analysis Support
    "compare_columns": support.compare_columns,
    "detect_suspicious_relationships": support.detect_suspicious_relationships,
    "query_rows": support.query_rows,
}


def execute_analysis_tool(
    name: str,
    arguments: dict[str, Any],
    df: pd.DataFrame,
    session_schema: dict[str, Any] | None = None,
    session_metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Validate and execute a registered analysis tool safely without mutating df."""
    tool = TOOL_REGISTRY.get(name)
    if tool is None:
        return {"error": f"Unknown analysis tool: '{name}'."}

    if not isinstance(arguments, dict):
        return {"error": "Tool arguments must be a JSON object."}

    safe_args = dict(arguments)
    if name == "validate_schema" and not safe_args.get("schema") and session_schema:
        safe_args["schema"] = session_schema
    if name == "check_fair_metadata":
        if not safe_args.get("metadata") and session_metadata:
            safe_args["metadata"] = session_metadata
        if not safe_args.get("schema") and session_schema:
            safe_args["schema"] = session_schema
    if name == "detect_pii":
        if not safe_args.get("metadata") and session_metadata:
            safe_args["metadata"] = session_metadata
        if not safe_args.get("schema") and session_schema:
            safe_args["schema"] = session_schema

    try:
        raw_result = tool(df, **safe_args)
        return to_json_safe(raw_result)
    except TypeError as type_err:
        return {"error": f"Invalid arguments for tool '{name}': {type_err}"}
    except Exception as error:
        return {"error": f"Tool '{name}' execution failed: {error}"}
