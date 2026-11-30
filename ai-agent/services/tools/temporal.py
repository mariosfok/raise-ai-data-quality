"""Temporal & date quality checks for RAISE Suite datasets.

Detects three common issues in date/time columns:
  1. Mixed date formats within the same column (e.g. "2024-05-01" vs "01/05/2024").
  2. Implausible or far-future dates (year < 1900 or year > current_year + 1).
  3. Inverted date ranges across related columns (e.g. end_date < start_date).
"""

from __future__ import annotations

import datetime as dt
import re
from typing import Any

import pandas as pd

from .core import (
    build_column_scan_metadata,
    extract_clean_series,
    infer_column_type,
    parse_datetime,
    validate_columns,
    validate_dataframe,
)

# Common date string shapes used to spot inconsistent formatting inside a column
DATE_FORMAT_SHAPES: list[tuple[str, re.Pattern[str]]] = [
    ("YYYY-MM-DD", re.compile(r"^\d{4}-\d{2}-\d{2}$")),
    ("ISO_TIMESTAMP", re.compile(r"^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}")),
    ("YYYY/MM/DD", re.compile(r"^\d{4}/\d{2}/\d{2}$")),
    ("DD/MM/YYYY_or_MM/DD/YYYY", re.compile(r"^\d{1,2}/\d{1,2}/\d{4}$")),
    ("DD-MM-YYYY_or_MM-DD-YYYY", re.compile(r"^\d{1,2}-\d{1,2}-\d{4}$")),
    ("DD.MM.YYYY", re.compile(r"^\d{1,2}\.\d{1,2}\.\d{4}$")),
]

# Column-name keywords that indicate a column holds dates or timestamps
DATE_NAME_TOKENS = {
    "date",
    "time",
    "timestamp",
    "dob",
    "birth",
    "created",
    "updated",
    "start",
    "end",
    "admission",
    "discharge",
}

# Pairs of (start_keyword, end_keyword) whose columns should satisfy start <= end
DATE_RANGE_PAIRS: list[tuple[str, str]] = [
    ("start", "end"),
    ("admission", "discharge"),
    ("birth", "death"),
    ("created", "updated"),
    ("hire", "termination"),
    ("check_in", "check_out"),
    ("open", "close"),
]


def _classify_date_shape(value: str) -> str | None:
    """Return the format label for a date string, or None if unrecognized."""
    for label, pattern in DATE_FORMAT_SHAPES:
        if pattern.match(value):
            return label
    return None


def _looks_like_date_column(col_name: str, series: pd.Series) -> bool:
    """Return True if the column is inferred as datetime or has a date-like name with parseable dates."""
    meta = infer_column_type(series)
    if meta["inferred_type"] == "datetime":
        return True

    tokens = set(re.sub(r"[^a-z0-9]+", "_", col_name.strip().lower()).split("_"))
    if tokens & DATE_NAME_TOKENS:
        _, non_empty, _ = extract_clean_series(series)
        if not non_empty.empty and parse_datetime(non_empty).notna().any():
            return True
    return False


def check_temporal_consistency(
    df: pd.DataFrame,
    columns: list[str] | None = None,
) -> dict[str, Any]:
    """Check date columns for mixed formats, implausible/future years, and inverted ranges."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    min_year = 1900
    max_year = dt.datetime.now().year + 1

    date_columns: list[str] = []
    parsed_by_col: dict[str, pd.Series] = {}
    issues: list[dict[str, Any]] = []

    # Step 1: Inspect every date column individually
    for col in target_cols:
        series = df[col]
        if not _looks_like_date_column(col, series):
            continue

        date_columns.append(col)
        _, non_empty, _ = extract_clean_series(series)
        if non_empty.empty:
            continue

        # 1a. Check for mixed date formats in the same column
        shape_counts: dict[str, int] = {}
        shape_examples: dict[str, str] = {}
        for val in non_empty.tolist():
            shape = _classify_date_shape(str(val))
            if shape:
                shape_counts[shape] = shape_counts.get(shape, 0) + 1
                shape_examples.setdefault(shape, str(val))

        if len(shape_counts) > 1:
            issues.append({
                "column": col,
                "issue": "mixed_date_formats",
                "severity": "medium",
                "formats": shape_counts,
                "examples": list(shape_examples.values())[:5],
                "row_indices": [int(i) for i in non_empty.index.tolist()[:20]],
            })

        # 1b. Parse dates and check for implausible or far-future years
        parsed = parse_datetime(non_empty)
        # Reindex to full df.index so we can compare pairs of columns row-by-row later
        parsed_by_col[col] = parsed.reindex(df.index)

        valid_dates = parsed.dropna()
        if not valid_dates.empty:
            years = valid_dates.dt.year
            bad_mask = (years < min_year) | (years > max_year)
            bad_rows = non_empty.loc[valid_dates[bad_mask].index]
            if not bad_rows.empty:
                issues.append({
                    "column": col,
                    "issue": "implausible_or_future_dates",
                    "severity": "high",
                    "count": int(len(bad_rows)),
                    "allowed_year_range": [min_year, max_year],
                    "row_indices": [int(i) for i in bad_rows.index.tolist()[:20]],
                    "examples": bad_rows.head(5).tolist(),
                })

    # Step 2: Check known start/end column pairs for inverted intervals (end < start)
    norm_to_col = {
        re.sub(r"[^a-z0-9]+", "_", c.strip().lower()).strip("_"): c
        for c in date_columns
    }
    checked_pairs: set[tuple[str, str]] = set()

    for start_kw, end_kw in DATE_RANGE_PAIRS:
        start_matches = [c for norm, c in norm_to_col.items() if start_kw in norm]
        end_matches = [c for norm, c in norm_to_col.items() if end_kw in norm]

        for s_col in start_matches:
            for e_col in end_matches:
                if s_col == e_col or (s_col, e_col) in checked_pairs:
                    continue
                checked_pairs.add((s_col, e_col))

                s_dates = parsed_by_col.get(s_col)
                e_dates = parsed_by_col.get(e_col)
                if s_dates is None or e_dates is None:
                    continue

                both_valid = s_dates.notna() & e_dates.notna()
                inverted_mask = both_valid & (e_dates < s_dates)
                if inverted_mask.any():
                    bad_idx = df.index[inverted_mask].tolist()
                    examples = [
                        f"{df.loc[i, s_col]} > {df.loc[i, e_col]}"
                        for i in bad_idx[:5]
                    ]
                    issues.append({
                        "column": e_col,
                        "related_column": s_col,
                        "issue": "inverted_date_range",
                        "severity": "high",
                        "count": int(len(bad_idx)),
                        "row_indices": [int(i) for i in bad_idx[:20]],
                        "examples": examples,
                    })

    return {
        "date_columns_checked": date_columns,
        "temporal_issues_found": len(issues) > 0,
        "issues_count": len(issues),
        "issues": issues,
        **scan_meta,
    }
