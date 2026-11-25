from __future__ import annotations

from typing import Any

import numpy as np
import pandas as pd

from .core import (
    build_column_scan_metadata,
    extract_clean_series,
    infer_column_type,
    parse_datetime,
    parse_numeric,
    to_json_safe,
    validate_column,
    validate_columns,
    validate_dataframe,
)


def dataset_overview(df: pd.DataFrame) -> dict[str, Any]:
    """High-level structural summary of the dataset."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    row_count = len(df)
    col_count = len(df.columns)
    total_cells = row_count * col_count

    missing_per_col: dict[str, int] = {}
    row_has_missing = pd.Series(False, index=df.index)
    column_summaries: list[dict[str, Any]] = []

    for col in df.columns:
        cleaned, _, _ = extract_clean_series(df[col])
        is_na = cleaned.isna()
        missing_count = int(is_na.sum())
        missing_per_col[str(col)] = missing_count
        row_has_missing = row_has_missing | is_na

        meta = infer_column_type(df[col])
        column_summaries.append({
            "column": str(col),
            "inferred_type": meta["inferred_type"],
            "missing_count": missing_count,
            "distinct_count": meta["distinct_count"],
        })

    total_missing = sum(missing_per_col.values())
    complete_rows = int((~row_has_missing).sum())
    duplicate_rows = int(df.duplicated().sum())

    return to_json_safe({
        "row_count": row_count,
        "column_count": col_count,
        "total_cells": total_cells,
        "missing_cells": total_missing,
        "missing_percentage": round((total_missing / total_cells) * 100, 2) if total_cells else 0.0,
        "complete_rows": complete_rows,
        "complete_rows_percentage": round((complete_rows / row_count) * 100, 2) if row_count else 0.0,
        "duplicate_rows": duplicate_rows,
        "duplicate_rows_percentage": round((duplicate_rows / row_count) * 100, 2) if row_count else 0.0,
        "columns": column_summaries,
    })


def profile_columns(df: pd.DataFrame, columns: list[str] | None = None) -> dict[str, Any]:
    """Detailed profiling for all or selected columns (types, missing, uniqueness, stats, top values)."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    profiles: list[dict[str, Any]] = []

    for col in target_cols:
        series = df[col]
        cleaned, non_empty, _ = extract_clean_series(series)
        info = infer_column_type(series)
        info["column"] = col
        info["sample_values"] = non_empty.head(5).tolist()

        if non_empty.empty:
            profiles.append(info)
            continue

        num_series = parse_numeric(non_empty).dropna()
        if not num_series.empty:
            info["numeric_summary"] = {
                "valid_numeric_count": int(len(num_series)),
                "non_numeric_count": int(len(non_empty) - len(num_series)),
                "min": float(num_series.min()),
                "max": float(num_series.max()),
                "mean": float(num_series.mean()),
                "median": float(num_series.median()),
                "std": float(num_series.std()) if len(num_series) >= 2 else None,
            }

        if info["inferred_type"] == "datetime":
            dt_series = parse_datetime(non_empty).dropna()
            if not dt_series.empty:
                min_dt = dt_series.min()
                max_dt = dt_series.max()
                info["datetime_summary"] = {
                    "valid_datetime_count": int(len(dt_series)),
                    "min_date": min_dt.isoformat(),
                    "max_date": max_dt.isoformat(),
                    "span_days": int((max_dt - min_dt).days),
                }

        if info["inferred_type"] in {"categorical", "text", "identifier", "boolean", "mixed"}:
            vc = non_empty.value_counts().head(5)
            lengths = non_empty.str.len()
            info["categorical_summary"] = {
                "top_values": [
                    {
                        "value": str(k),
                        "count": int(v),
                        "percentage": round((int(v) / len(non_empty)) * 100, 2),
                    }
                    for k, v in vc.items()
                ],
                "min_length": int(lengths.min()),
                "max_length": int(lengths.max()),
                "avg_length": round(float(lengths.mean()), 2),
            }

        profiles.append(info)

    return to_json_safe({
        "profiled_columns_count": len(profiles),
        **scan_meta,
        "profiles": profiles,
    })


def get_value_distribution(
    df: pd.DataFrame,
    column: str,
    top_n: int = 15,
    bins: int = 10,
) -> dict[str, Any]:
    """Compute frequency distribution for categorical columns and histogram bins + top values for numeric columns."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}
    col_err = validate_column(df, column)
    if col_err:
        return {"error": col_err}

    safe_top_n = max(1, min(int(top_n), 50))
    safe_bins = max(2, min(int(bins), 30))

    cleaned, non_empty, _ = extract_clean_series(df[column])
    missing_count = int(cleaned.isna().sum())
    meta = infer_column_type(df[column])

    vc = non_empty.value_counts()
    top_items = [
        {
            "value": str(k),
            "count": int(v),
            "percentage_of_non_missing": round((int(v) / len(non_empty)) * 100, 2) if len(non_empty) else 0.0,
        }
        for k, v in vc.head(safe_top_n).items()
    ]

    result: dict[str, Any] = {
        "column": column,
        "inferred_type": meta["inferred_type"],
        "total_rows": len(df),
        "non_missing_count": len(non_empty),
        "missing_count": missing_count,
        "distinct_count": int(non_empty.nunique()),
        "top_values": top_items,
        "other_distinct_values_count": max(0, int(non_empty.nunique()) - len(top_items)),
    }

    num_series = parse_numeric(non_empty).dropna()
    if len(num_series) >= 2 and num_series.nunique() > 1:
        counts, edges = np.histogram(num_series.to_numpy(), bins=min(safe_bins, int(num_series.nunique())))
        histogram = []
        for idx, count in enumerate(counts):
            histogram.append({
                "bin_start": float(edges[idx]),
                "bin_end": float(edges[idx + 1]),
                "count": int(count),
                "percentage": round((int(count) / len(num_series)) * 100, 2),
            })
        result["numeric_histogram"] = histogram

    return to_json_safe(result)
