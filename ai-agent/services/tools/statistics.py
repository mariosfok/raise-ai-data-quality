from __future__ import annotations

from typing import Any

import pandas as pd

from .core import (
    build_column_scan_metadata,
    extract_clean_series,
    parse_numeric,
    to_json_safe,
    validate_column,
    validate_columns,
    validate_dataframe,
)


def compute_statistics(df: pd.DataFrame, columns: list[str] | None = None) -> dict[str, Any]:
    """
    Compute detailed descriptive statistics (mean, median, mode, std, variance, min, max,
    quantiles, IQR, skewness, kurtosis) for numeric columns.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    stats_list: list[dict[str, Any]] = []
    skipped_non_numeric: list[str] = []

    for col in target_cols:
        cleaned, non_empty, _ = extract_clean_series(df[col])
        num_s = parse_numeric(non_empty).dropna()

        if num_s.empty:
            skipped_non_numeric.append(col)
            continue

        n = len(num_s)
        q05 = float(num_s.quantile(0.05))
        q25 = float(num_s.quantile(0.25))
        q50 = float(num_s.quantile(0.50))
        q75 = float(num_s.quantile(0.75))
        q95 = float(num_s.quantile(0.95))
        modes = num_s.mode()

        stats_list.append({
            "column": col,
            "valid_numeric_count": n,
            "missing_count": int(cleaned.isna().sum()),
            "non_numeric_count": int(len(non_empty) - n),
            "mean": float(num_s.mean()),
            "median": q50,
            "mode": [float(m) for m in modes.head(5).tolist()] if not modes.empty else [],
            "std": float(num_s.std()) if n >= 2 else None,
            "variance": float(num_s.var()) if n >= 2 else None,
            "min": float(num_s.min()),
            "max": float(num_s.max()),
            "range": float(num_s.max() - num_s.min()),
            "quantiles": {
                "p05": q05,
                "p25_q1": q25,
                "p50_median": q50,
                "p75_q3": q75,
                "p95": q95,
            },
            "iqr": float(q75 - q25),
            "skewness": float(num_s.skew()) if n >= 3 and num_s.std() > 0 else None,
            "kurtosis": float(num_s.kurt()) if n >= 4 and num_s.std() > 0 else None,
        })

    if not stats_list:
        return to_json_safe({
            "error": "No numeric observations found in the requested columns.",
            **scan_meta,
            "skipped_non_numeric_columns": skipped_non_numeric,
        })

    return to_json_safe({
        "analyzed_numeric_columns": len(stats_list),
        **scan_meta,
        "skipped_non_numeric_columns": skipped_non_numeric,
        "statistics": stats_list,
    })


def analyze_correlations(
    df: pd.DataFrame,
    columns: list[str] | None = None,
    method: str = "pearson",
    min_abs_corr: float = 0.3,
) -> dict[str, Any]:
    """Compute pairwise Pearson or Spearman correlations across numeric columns."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    norm_method = str(method).lower().strip()
    if norm_method not in {"pearson", "spearman"}:
        return {"error": "Parameter 'method' must be either 'pearson' or 'spearman'."}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    numeric_dict: dict[str, pd.Series] = {}
    for col in target_cols:
        raw_stripped = df[col].astype("string").str.strip()
        num_s = pd.to_numeric(raw_stripped, errors="coerce").astype("float64")
        if num_s.notna().sum() >= 2 and num_s.dropna().nunique() > 1:
            numeric_dict[col] = num_s

    if len(numeric_dict) < 2:
        return to_json_safe({
            "error": "At least two numeric columns with non-zero variance are required for correlation analysis.",
            **scan_meta,
        })

    num_df = pd.DataFrame(numeric_dict)
    corr_matrix = num_df.corr(method=norm_method)

    cols_list = list(num_df.columns)
    notable_pairs: list[dict[str, Any]] = []

    for i in range(len(cols_list)):
        for j in range(i + 1, len(cols_list)):
            col_a = cols_list[i]
            col_b = cols_list[j]
            val = corr_matrix.loc[col_a, col_b]
            if pd.isna(val):
                continue
            r = float(val)
            abs_r = abs(r)
            if abs_r >= float(min_abs_corr):
                overlap = int(num_df[[col_a, col_b]].dropna().shape[0])
                strength = (
                    "very_strong" if abs_r >= 0.8
                    else "strong" if abs_r >= 0.6
                    else "moderate" if abs_r >= 0.4
                    else "weak"
                )
                notable_pairs.append({
                    "column_a": col_a,
                    "column_b": col_b,
                    "correlation": round(r, 4),
                    "direction": "positive" if r >= 0 else "negative",
                    "strength": strength,
                    "paired_observations": overlap,
                })

    notable_pairs.sort(key=lambda x: abs(x["correlation"]), reverse=True)

    return to_json_safe({
        "method": norm_method,
        "min_abs_corr_filter": float(min_abs_corr),
        **scan_meta,
        "numeric_columns_analyzed": cols_list,
        "notable_pairs": notable_pairs[:30],
        "correlation_matrix": corr_matrix.round(4).to_dict(),
    })


def grouped_statistics(
    df: pd.DataFrame,
    group_by: str,
    target_column: str,
    top_n: int = 20,
) -> dict[str, Any]:
    """Aggregate statistics of target_column grouped by categories in group_by."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    for col in (group_by, target_column):
        col_err = validate_column(df, col)
        if col_err:
            return {"error": col_err}

    if group_by == target_column:
        return {"error": "'group_by' and 'target_column' must be different columns."}

    safe_top_n = max(1, min(int(top_n), 50))
    grp_clean, _, _ = extract_clean_series(df[group_by])
    tgt_clean, tgt_non_empty, _ = extract_clean_series(df[target_column])

    grp_filled = grp_clean.fillna("(missing)")
    tgt_numeric = pd.to_numeric(tgt_clean, errors="coerce").astype("float64")
    is_numeric_target = tgt_numeric.notna().sum() > 0 and (
        tgt_numeric.notna().sum() >= 0.5 * len(tgt_non_empty) if len(tgt_non_empty) > 0 else False
    )

    working = pd.DataFrame({
        "group": grp_filled,
        "target_str": tgt_clean,
        "target_num": tgt_numeric,
    })

    group_counts = working["group"].value_counts().head(safe_top_n)
    groups_output: list[dict[str, Any]] = []

    for grp_val, total_grp_rows in group_counts.items():
        sub = working[working["group"] == grp_val]
        entry: dict[str, Any] = {
            "group": str(grp_val),
            "row_count": int(total_grp_rows),
            "target_missing_count": int(sub["target_str"].isna().sum()),
        }
        if is_numeric_target:
            valid_nums = sub["target_num"].dropna()
            if not valid_nums.empty:
                entry["mean"] = float(valid_nums.mean())
                entry["median"] = float(valid_nums.median())
                entry["std"] = float(valid_nums.std()) if len(valid_nums) >= 2 else None
                entry["min"] = float(valid_nums.min())
                entry["max"] = float(valid_nums.max())
        else:
            valid_strs = sub["target_str"].dropna()
            entry["distinct_values"] = int(valid_strs.nunique())
            if not valid_strs.empty:
                top_mode = valid_strs.value_counts().iloc[0]
                top_label = valid_strs.value_counts().index[0]
                entry["most_frequent_value"] = str(top_label)
                entry["most_frequent_count"] = int(top_mode)

        groups_output.append(entry)

    return to_json_safe({
        "group_by": group_by,
        "target_column": target_column,
        "target_treated_as": "numeric" if is_numeric_target else "categorical",
        "total_distinct_groups": int(grp_filled.nunique()),
        "returned_groups_count": len(groups_output),
        "groups": groups_output,
    })
