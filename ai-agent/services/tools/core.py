from __future__ import annotations

import datetime as dt
import math
import re
from typing import Any

import numpy as np
import pandas as pd

MAX_LIST_ITEMS = 25
MAX_COLUMNS_SCAN = 60

MISSING_TOKENS = {"", "na", "n/a", "null", "none", "nan"}
# Text values that often stand for "no real value". They are reported only as
# *suspicious* (to be confirmed), never treated as missing automatically.
# Numeric sentinels such as 999 / -9999 are intentionally NOT listed: in many
# datasets they are legitimate values. Use the outlier tools to spot them.
PLACEHOLDER_TOKENS = {"?", "-", "--", "unknown", "tbd", "undefined", "n.a."}
BOOLEAN_TRUE_TOKENS = {"true", "yes", "y", "1", "ναι"}
BOOLEAN_FALSE_TOKENS = {"false", "no", "n", "0", "οχι", "όχι"}

DATE_HINT_PATTERN = re.compile(r"[-/:.T]|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)", re.IGNORECASE)
COMMA_DECIMAL_PATTERN = re.compile(r"^[+-]?\d+,\d+$")


def to_json_safe(value: Any) -> Any:
    """Recursively convert NumPy/Pandas objects into native JSON-serializable Python types."""
    if value is None or value is pd.NA or value is pd.NaT:
        return None
    if isinstance(value, (bool, np.bool_)):
        return bool(value)
    if isinstance(value, (int, np.integer)):
        return int(value)
    if isinstance(value, (float, np.floating)):
        f_val = float(value)
        if math.isnan(f_val) or math.isinf(f_val):
            return None
        return round(f_val, 6)
    if isinstance(value, (pd.Timestamp, dt.datetime, dt.date)):
        return value.isoformat()
    if isinstance(value, np.ndarray):
        return [to_json_safe(item) for item in value.tolist()]
    if isinstance(value, (pd.Series, pd.Index)):
        return [to_json_safe(item) for item in value.tolist()]
    if isinstance(value, dict):
        return {str(k): to_json_safe(v) for k, v in value.items()}
    if isinstance(value, (list, tuple, set)):
        return [to_json_safe(item) for item in value]
    try:
        if pd.isna(value):
            return None
    except (TypeError, ValueError):
        pass
    return value


def truncate_items(items: list[Any], limit: int = MAX_LIST_ITEMS) -> dict[str, Any]:
    """Cap list outputs to protect LLM context window while preserving exact counts."""
    safe_limit = max(1, min(int(limit), 100))
    total = len(items)
    return {
        "items": to_json_safe(items[:safe_limit]),
        "returned_count": min(total, safe_limit),
        "total_count": total,
        "truncated": total > safe_limit,
    }


def validate_dataframe(df: Any) -> str | None:
    """Validate that df is a usable DataFrame."""
    if df is None or not isinstance(df, pd.DataFrame):
        return "Dataset is not available or invalid."
    if len(df.columns) == 0:
        return "Dataset has no columns."
    if len(df) == 0:
        return "Dataset has 0 rows."
    return None


def validate_column(df: pd.DataFrame, column: Any) -> str | None:
    """Validate that a single column exists in df."""
    if not isinstance(column, str) or not column.strip():
        return "Column name must be a non-empty string."
    if column not in df.columns:
        return (
            f"Column '{column}' was not found. "
            f"Available columns: {[str(c) for c in df.columns[:50]]}"
        )
    return None


def validate_columns(
    df: pd.DataFrame,
    columns: list[str] | None,
    max_columns: int | None = MAX_COLUMNS_SCAN,
) -> tuple[list[str], str | None]:
    """
    Validate an explicit list of columns or default to dataset columns.
    When 'columns' is None and 'max_columns' is set, caps the default scan to
    'max_columns' (default MAX_COLUMNS_SCAN = 60). Pass max_columns=None to scan all columns.
    """
    if columns is None:
        all_cols = [str(c) for c in df.columns]
        if max_columns is not None:
            return all_cols[:max_columns], None
        return all_cols, None
    if not isinstance(columns, list) or not columns:
        return [], "'columns' must be a non-empty list of column names."
    missing = [c for c in columns if c not in df.columns]
    if missing:
        return [], (
            f"Columns not found: {missing}. "
            f"Available columns: {[str(c) for c in df.columns[:50]]}"
        )
    seen: set[str] = set()
    ordered = [c for c in columns if not (c in seen or seen.add(c))]
    return ordered, None


def build_column_scan_metadata(
    df: pd.DataFrame,
    target_cols: list[str],
    columns_requested: list[str] | None,
    max_columns: int | None = MAX_COLUMNS_SCAN,
) -> dict[str, Any]:
    """
    Explicitly report whether the analysis covered all dataset columns, an explicit subset,
    or was capped by MAX_COLUMNS_SCAN so partial scans are never presented as complete.
    """
    total_cols = len(df.columns)
    evaluated_cols = len(target_cols)
    truncated = bool(
        columns_requested is None
        and max_columns is not None
        and total_cols > evaluated_cols
    )
    if truncated:
        scope = "partial_column_cap"
    elif columns_requested is not None and evaluated_cols < total_cols:
        scope = "selected_columns"
    else:
        scope = "full_dataset"

    meta: dict[str, Any] = {
        "total_dataset_columns": total_cols,
        "evaluated_columns_count": evaluated_cols,
        "columns_truncated": truncated,
        "max_columns_scan_limit": max_columns if columns_requested is None else None,
        "analysis_scope": scope,
    }
    if truncated:
        meta["scope_note"] = (
            f"Partial analysis: evaluated the first {evaluated_cols} of {total_cols} columns "
            f"(MAX_COLUMNS_SCAN={max_columns}). Pass explicit 'columns' to analyze remaining columns."
        )
    return meta


def extract_clean_series(series: pd.Series) -> tuple[pd.Series, pd.Series, int]:
    """
    Return:
      - stripped string series with missing tokens normalized to pd.NA
      - non-empty string series (pd.NA dropped)
      - count of values that had leading/trailing whitespace
    Does NOT mutate the original Series.
    """
    raw_str = series.astype("string")
    non_null_raw = raw_str.dropna()
    stripped = raw_str.str.strip()

    whitespace_count = int((non_null_raw != stripped.dropna()).sum())

    lowered = stripped.str.lower()
    is_missing_token = lowered.isin(MISSING_TOKENS)
    cleaned = stripped.mask(is_missing_token, pd.NA)
    non_empty = cleaned.dropna()
    return cleaned, non_empty, whitespace_count


def parse_numeric(non_empty: pd.Series) -> pd.Series:
    """Strictly parse standard numeric strings to float/int without mutating inputs."""
    if non_empty.empty:
        return pd.Series(dtype="float64")
    return pd.to_numeric(non_empty, errors="coerce").astype("float64")


def parse_datetime(non_empty: pd.Series) -> pd.Series:
    """Safely parse datetime strings while avoiding false positives on pure numbers."""
    if non_empty.empty:
        return pd.Series(dtype="datetime64[ns]")
    has_date_hints = non_empty.str.contains(DATE_HINT_PATTERN, regex=True, na=False)
    candidates = non_empty.where(has_date_hints, pd.NA)
    return pd.to_datetime(candidates, format="mixed", errors="coerce")


def infer_column_type(series: pd.Series) -> dict[str, Any]:
    """
    Infer semantic column type from string/mixed CSV values without arbitrary assumptions.
    """
    cleaned, non_empty, whitespace_count = extract_clean_series(series)
    total_count = len(series)
    non_empty_count = len(non_empty)
    missing_count = total_count - non_empty_count

    if non_empty_count == 0:
        return {
            "inferred_type": "empty",
            "total_count": total_count,
            "non_missing_count": 0,
            "missing_count": missing_count,
            "whitespace_padded_count": 0,
        }

    lowered = non_empty.str.lower()
    bool_mask = lowered.isin(BOOLEAN_TRUE_TOKENS | BOOLEAN_FALSE_TOKENS)
    bool_ratio = float(bool_mask.mean())

    numeric_series = parse_numeric(non_empty)
    valid_numeric = numeric_series.dropna()
    numeric_ratio = float(len(valid_numeric) / non_empty_count)

    dt_series = parse_datetime(non_empty)
    valid_dt = dt_series.dropna()
    datetime_ratio = float(len(valid_dt) / non_empty_count)

    distinct_count = int(non_empty.nunique())
    uniqueness_ratio = distinct_count / non_empty_count

    inferred_type = "text"
    subtype = None

    strict_word_bool = lowered.isin(BOOLEAN_TRUE_TOKENS - {"1"} | BOOLEAN_FALSE_TOKENS - {"0"})
    if strict_word_bool.mean() >= 0.8:
        inferred_type = "boolean"
    elif numeric_ratio >= 0.8:
        inferred_type = "numeric"
        is_int = bool((valid_numeric % 1 == 0).all())
        if bool_ratio == 1.0 and set(lowered.unique()).issubset({"0", "1"}):
            subtype = "binary_numeric"
        else:
            subtype = "integer" if is_int else "float"
    elif datetime_ratio >= 0.8:
        inferred_type = "datetime"
    elif 0.15 <= numeric_ratio < 0.8 or 0.15 <= datetime_ratio < 0.8:
        inferred_type = "mixed"
    else:
        avg_len = float(non_empty.str.len().mean())
        has_spaces = bool(non_empty.str.contains(r"\s", regex=True).any())
        if distinct_count <= 50 and uniqueness_ratio <= 0.5:
            inferred_type = "categorical"
        elif uniqueness_ratio >= 0.95 and non_empty_count >= 5 and not has_spaces and avg_len <= 64:
            inferred_type = "identifier"
        else:
            inferred_type = "text"

    result: dict[str, Any] = {
        "inferred_type": inferred_type,
        "total_count": total_count,
        "non_missing_count": non_empty_count,
        "missing_count": missing_count,
        "missing_percentage": round((missing_count / total_count) * 100, 2) if total_count else 0.0,
        "distinct_count": distinct_count,
        "uniqueness_ratio": round(uniqueness_ratio, 4),
        "whitespace_padded_count": whitespace_count,
    }
    if subtype:
        result["subtype"] = subtype
    if inferred_type == "mixed":
        result["type_breakdown"] = {
            "numeric_count": int(len(valid_numeric)),
            "datetime_count": int(len(valid_dt)),
            "other_string_count": int(non_empty_count - len(valid_numeric) - len(valid_dt)),
        }
    return result
