from __future__ import annotations

from difflib import SequenceMatcher
from typing import Any

import numpy as np
import pandas as pd
from sklearn.ensemble import IsolationForest

from .core import (
    build_column_scan_metadata,
    extract_clean_series,
    infer_column_type,
    to_json_safe,
    validate_column,
    validate_columns,
    validate_dataframe,
)


def detect_numeric_outliers(
    df: pd.DataFrame,
    column: str,
    method: str = "iqr",
    threshold: float | None = None,
    limit: int = 20,
) -> dict[str, Any]:
    """
    Detect univariate statistical outliers in a numeric column using IQR, Z-score,
    or Modified Z-score (MAD). Clearly distinguishes statistical outliers from data errors.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}
    col_err = validate_column(df, column)
    if col_err:
        return {"error": col_err}

    norm_method = str(method).lower().strip()
    if norm_method not in {"iqr", "zscore", "modified_zscore"}:
        return {"error": "Parameter 'method' must be 'iqr', 'zscore', or 'modified_zscore'."}

    safe_limit = max(1, min(int(limit), 50))
    raw_stripped = df[column].astype("string").str.strip()
    num_s = pd.to_numeric(raw_stripped, errors="coerce").astype("float64")
    valid = num_s.dropna()

    if len(valid) < 4:
        return {"error": f"Not enough numeric observations in '{column}' (found {len(valid)}, need at least 4)."}

    outlier_samples: list[dict[str, Any]] = []

    if norm_method == "iqr":
        k = float(threshold) if threshold is not None else 1.5
        if k <= 0:
            return {"error": "IQR multiplier threshold must be positive."}
        q1 = float(valid.quantile(0.25))
        q3 = float(valid.quantile(0.75))
        iqr = q3 - q1
        lower = q1 - k * iqr
        upper = q3 + k * iqr

        mask = (valid < lower) | (valid > upper)
        outliers = valid[mask]
        for idx, val in outliers.head(safe_limit).items():
            outlier_samples.append({
                "row_index": int(idx),
                "value": float(val),
                "direction": "below_lower_bound" if float(val) < lower else "above_upper_bound",
            })

        bounds_info = {
            "q1": q1,
            "q3": q3,
            "iqr": iqr,
            "multiplier": k,
            "lower_bound": lower,
            "upper_bound": upper,
        }

    elif norm_method == "zscore":
        z_thresh = float(threshold) if threshold is not None else 3.0
        if z_thresh <= 0:
            return {"error": "Z-score threshold must be positive."}
        mean = float(valid.mean())
        std = float(valid.std())
        if std == 0:
            return {
                "column": column,
                "method": "zscore",
                "outlier_count": 0,
                "note": "Column has zero standard deviation (all values are identical).",
            }
        z_scores = (valid - mean) / std
        outliers = valid[z_scores.abs() > z_thresh]
        for idx, val in outliers.head(safe_limit).items():
            outlier_samples.append({
                "row_index": int(idx),
                "value": float(val),
                "z_score": round(float(z_scores.loc[idx]), 4),
            })
        bounds_info = {
            "mean": mean,
            "std": std,
            "z_threshold": z_thresh,
        }

    else:
        mz_thresh = float(threshold) if threshold is not None else 3.5
        if mz_thresh <= 0:
            return {"error": "Modified Z-score threshold must be positive."}
        median = float(valid.median())
        mad = float((valid - median).abs().median())
        if mad == 0:
            return {
                "column": column,
                "method": "modified_zscore",
                "outlier_count": 0,
                "note": "Median Absolute Deviation (MAD) is 0; at least 50% of values are identical.",
            }
        mod_z = 0.6745 * (valid - median) / mad
        outliers = valid[mod_z.abs() > mz_thresh]
        for idx, val in outliers.head(safe_limit).items():
            outlier_samples.append({
                "row_index": int(idx),
                "value": float(val),
                "modified_z_score": round(float(mod_z.loc[idx]), 4),
            })
        bounds_info = {
            "median": median,
            "mad": mad,
            "modified_z_threshold": mz_thresh,
        }

    return to_json_safe({
        "column": column,
        "method": norm_method,
        "classification_note": (
            "Statistical outliers represent extreme values relative to the distribution; "
            "verify domain context before treating them as data quality errors."
        ),
        "valid_numeric_count": len(valid),
        "outlier_count": int(len(outliers)),
        "outlier_percentage": round((len(outliers) / len(valid)) * 100, 2),
        "parameters": bounds_info,
        "outliers_sample": outlier_samples,
    })


def detect_multivariate_anomalies(
    df: pd.DataFrame,
    columns: list[str] | None = None,
    contamination: float = 0.05,
    limit: int = 20,
) -> dict[str, Any]:
    """
    Detect multivariate anomalies across numeric features using Scikit-learn Isolation Forest.
    Works on an internal copy; original DataFrame remains untouched.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    safe_contam = max(0.005, min(float(contamination), 0.5))
    safe_limit = max(1, min(int(limit), 50))

    numeric_cols: dict[str, pd.Series] = {}
    for col in target_cols:
        raw_stripped = df[col].astype("string").str.strip()
        num_s = pd.to_numeric(raw_stripped, errors="coerce").astype("float64")
        if num_s.notna().sum() >= max(10, int(0.5 * len(df))) and num_s.dropna().nunique() > 1:
            numeric_cols[col] = num_s

    if len(numeric_cols) < 2:
        return to_json_safe({
            "error": (
                "Isolation Forest requires at least 2 numeric columns with sufficient observations "
                "and non-zero variance."
            ),
            **scan_meta,
        })

    feature_df = pd.DataFrame(numeric_cols)
    usable_df = feature_df.dropna(how="all")
    if len(usable_df) < 10:
        return {"error": f"Isolation Forest requires at least 10 usable rows (found {len(usable_df)})."}

    medians = usable_df.median()
    imputed_df = usable_df.fillna(medians)
    iqrs = (usable_df.quantile(0.75) - usable_df.quantile(0.25)).replace(0, 1.0)

    model = IsolationForest(
        contamination=safe_contam,
        random_state=42,
        n_estimators=100,
    )
    preds = model.fit_predict(imputed_df.to_numpy())
    scores = model.decision_function(imputed_df.to_numpy())

    anomaly_mask = preds == -1
    anomaly_indices = usable_df.index[anomaly_mask]
    anomaly_scores = scores[anomaly_mask]

    order = np.argsort(anomaly_scores)
    sorted_indices = anomaly_indices[order]
    sorted_scores = anomaly_scores[order]

    anomalous_rows: list[dict[str, Any]] = []
    for idx, score in zip(sorted_indices[:safe_limit], sorted_scores[:safe_limit]):
        row_vals = usable_df.loc[idx].to_dict()
        rel_devs = ((imputed_df.loc[idx] - medians).abs() / iqrs).sort_values(ascending=False)
        top_drivers = [
            {
                "column": str(col_name),
                "value": to_json_safe(row_vals[col_name]),
                "column_median": float(medians[col_name]),
            }
            for col_name in rel_devs.head(3).index
        ]
        anomalous_rows.append({
            "row_index": int(idx),
            "anomaly_score": round(float(score), 4),
            "values": row_vals,
            "primary_deviating_features": top_drivers,
        })

    return to_json_safe({
        "method": "IsolationForest",
        **scan_meta,
        "features_used": list(numeric_cols.keys()),
        "evaluated_rows": len(usable_df),
        "contamination_setting": safe_contam,
        "anomalies_detected_count": int(anomaly_mask.sum()),
        "anomalies_percentage": round((int(anomaly_mask.sum()) / len(usable_df)) * 100, 2),
        "anomalous_rows_sample": anomalous_rows,
    })


def detect_categorical_and_pattern_anomalies(
    df: pd.DataFrame,
    column: str,
    rarity_threshold: float = 0.02,
    limit: int = 20,
) -> dict[str, Any]:
    """
    Detect rare categorical values, potential typos/near-duplicates to frequent categories,
    and structural pattern outliers (e.g., inconsistent string lengths or character formats).
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}
    col_err = validate_column(df, column)
    if col_err:
        return {"error": col_err}

    safe_limit = max(1, min(int(limit), 50))
    safe_rarity = max(0.0001, min(float(rarity_threshold), 0.25))

    _, non_empty, _ = extract_clean_series(df[column])
    n = len(non_empty)
    if n == 0:
        return {"error": f"Column '{column}' has no non-missing values."}

    meta = infer_column_type(df[column])
    vc = non_empty.value_counts()

    rare_values: list[dict[str, Any]] = []
    near_matches: list[dict[str, Any]] = []

    frequent_cats = [str(k) for k, v in vc.items() if (v / n) >= 0.05][:40]

    for val, cnt in vc.items():
        freq = cnt / n
        val_str = str(val)
        if freq < safe_rarity and cnt <= 5:
            rare_entry: dict[str, Any] = {
                "value": val_str,
                "count": int(cnt),
                "percentage": round(freq * 100, 3),
            }
            best_match = None
            best_ratio = 0.0
            for freq_cat in frequent_cats:
                if val_str.lower() == freq_cat.lower():
                    continue
                ratio = SequenceMatcher(None, val_str.lower(), freq_cat.lower()).ratio()
                if ratio > best_ratio:
                    best_ratio = ratio
                    best_match = freq_cat
            if best_match and best_ratio >= 0.80:
                rare_entry["similar_frequent_category"] = best_match
                rare_entry["similarity"] = round(best_ratio, 3)
                near_matches.append(rare_entry)

            if len(rare_values) < safe_limit:
                rare_values.append(rare_entry)

    def to_shape(text: str) -> str:
        chars = []
        for ch in text:
            if ch.isalpha():
                chars.append("A")
            elif ch.isdigit():
                chars.append("9")
            elif ch.isspace():
                chars.append(" ")
            else:
                chars.append(ch)
        return "".join(chars)

    shapes = non_empty.apply(lambda x: to_shape(str(x)))
    shape_counts = shapes.value_counts()
    dominant_shape = str(shape_counts.index[0])
    dominant_ratio = float(shape_counts.iloc[0] / n)

    pattern_outliers: list[dict[str, Any]] = []
    if dominant_ratio >= 0.80 and len(shape_counts) > 1:
        non_matching = non_empty[shapes != dominant_shape]
        for idx, val in non_matching.head(safe_limit).items():
            pattern_outliers.append({
                "row_index": int(idx),
                "value": str(val),
                "observed_shape": to_shape(str(val)),
                "expected_dominant_shape": dominant_shape,
            })

    return to_json_safe({
        "column": column,
        "inferred_type": meta["inferred_type"],
        "non_missing_count": n,
        "distinct_count": int(non_empty.nunique()),
        "rare_values_threshold_pct": round(safe_rarity * 100, 2),
        "rare_values_sample": rare_values,
        "potential_typos_near_frequent_categories": near_matches[:safe_limit],
        "pattern_analysis": {
            "dominant_structural_shape": dominant_shape,
            "dominant_shape_coverage_pct": round(dominant_ratio * 100, 2),
            "pattern_outliers_count": int((shapes != dominant_shape).sum()) if dominant_ratio >= 0.80 else 0,
            "pattern_outliers_sample": pattern_outliers,
        },
    })
