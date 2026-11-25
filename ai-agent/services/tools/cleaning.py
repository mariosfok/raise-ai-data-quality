from __future__ import annotations

from difflib import SequenceMatcher
from typing import Any

import pandas as pd

from .core import (
    COMMA_DECIMAL_PATTERN,
    PLACEHOLDER_TOKENS,
    build_column_scan_metadata,
    extract_clean_series,
    infer_column_type,
    parse_numeric,
    to_json_safe,
    validate_column,
    validate_columns,
    validate_dataframe,
)


def suggest_cleaning_actions(df: pd.DataFrame, columns: list[str] | None = None) -> dict[str, Any]:
    """
    Generate non-destructive data cleaning recommendations with concrete before/after examples.
    Never modifies the underlying DataFrame.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    suggestions: list[dict[str, Any]] = []

    dup_count = int(df.duplicated().sum())
    if dup_count > 0:
        dup_indices = [int(i) for i in df.index[df.duplicated(keep="first")].tolist()[:10]]
        suggestions.append({
            "target": "dataset_rows",
            "issue_type": "exact_duplicate_rows",
            "risk_level": "requires_domain_review",
            "affected_count": dup_count,
            "recommendation": "Review and deduplicate exact duplicate rows while retaining the first occurrence.",
            "evidence_row_indices": dup_indices,
        })

    for col in target_cols:
        raw_str = df[col].astype("string")
        cleaned, non_empty, whitespace_count = extract_clean_series(df[col])
        meta = infer_column_type(df[col])
        inferred_type = meta["inferred_type"]
        missing_count = meta["missing_count"]
        missing_pct = meta["missing_percentage"]

        if whitespace_count > 0:
            non_null_raw = raw_str.dropna()
            dirty_ws = non_null_raw[non_null_raw != non_null_raw.str.strip()]
            examples = [
                {"before": str(v), "after": str(v).strip()}
                for v in dirty_ws.drop_duplicates().head(5)
            ]
            suggestions.append({
                "column": col,
                "issue_type": "leading_or_trailing_whitespace",
                "risk_level": "safe_standardization",
                "affected_count": whitespace_count,
                "recommendation": f"Trim leading and trailing whitespace in '{col}'.",
                "before_after_examples": examples,
            })

        if non_empty.empty:
            continue

        lowered = non_empty.str.lower()
        placeholders = non_empty[lowered.isin(PLACEHOLDER_TOKENS)]
        if not placeholders.empty:
            examples = [
                {"before": str(v), "after": None}
                for v in placeholders.drop_duplicates().head(5)
            ]
            suggestions.append({
                "column": col,
                "issue_type": "placeholder_strings",
                "risk_level": "requires_domain_review",
                "affected_count": int(len(placeholders)),
                "recommendation": f"Convert sentinel placeholder tokens in '{col}' to explicit null/missing values.",
                "before_after_examples": examples,
            })

        comma_vals = non_empty[non_empty.str.match(COMMA_DECIMAL_PATTERN, na=False)]
        if not comma_vals.empty:
            examples = [
                {"before": str(v), "after": float(str(v).replace(",", "."))}
                for v in comma_vals.drop_duplicates().head(5)
            ]
            suggestions.append({
                "column": col,
                "issue_type": "comma_decimal_format",
                "risk_level": "safe_standardization",
                "affected_count": int(len(comma_vals)),
                "recommendation": f"Normalize comma decimal separators to standard dot floats in '{col}'.",
                "before_after_examples": examples,
            })

        if inferred_type in {"categorical", "boolean"}:
            groups: dict[str, list[str]] = {}
            for val in non_empty.unique():
                groups.setdefault(str(val).lower(), []).append(str(val))
            inconsistent = [vals for vals in groups.values() if len(vals) > 1]
            if inconsistent:
                examples = []
                for variant_list in inconsistent[:5]:
                    canonical = max(variant_list, key=lambda x: int((non_empty == x).sum()))
                    for v in variant_list:
                        if v != canonical:
                            examples.append({"before": v, "after": canonical})
                suggestions.append({
                    "column": col,
                    "issue_type": "inconsistent_capitalization",
                    "risk_level": "safe_standardization",
                    "affected_count": sum(len(v) for v in inconsistent),
                    "recommendation": f"Standardize inconsistent casing in '{col}' to canonical category labels.",
                    "before_after_examples": examples[:6],
                })

            vc = non_empty.value_counts()
            n = len(non_empty)
            frequent = [str(k) for k, v in vc.items() if (v / n) >= 0.05][:30]
            typo_examples = []
            for val, cnt in vc.items():
                if cnt <= 3 and (cnt / n) < 0.02:
                    val_s = str(val)
                    for fc in frequent:
                        if val_s.lower() != fc.lower() and SequenceMatcher(None, val_s.lower(), fc.lower()).ratio() >= 0.82:
                            typo_examples.append({"before": val_s, "after": fc})
                            break
            if typo_examples:
                suggestions.append({
                    "column": col,
                    "issue_type": "suspected_categorical_typos",
                    "risk_level": "requires_domain_review",
                    "affected_count": len(typo_examples),
                    "recommendation": f"Verify suspected spelling variants in '{col}' against dominant categories.",
                    "before_after_examples": typo_examples[:5],
                })

        if missing_count > 0:
            if missing_pct > 50.0:
                suggestions.append({
                    "column": col,
                    "issue_type": "high_missingness",
                    "risk_level": "requires_domain_review",
                    "affected_count": missing_count,
                    "missing_percentage": missing_pct,
                    "recommendation": (
                        f"Column '{col}' has {missing_pct}% missing values. Avoid blind imputation; "
                        "evaluate dropping the column or keeping missingness explicit."
                    ),
                })
            elif inferred_type == "numeric":
                num_s = parse_numeric(non_empty).dropna()
                if not num_s.empty:
                    skew = float(num_s.skew()) if len(num_s) >= 3 and num_s.std() > 0 else 0.0
                    use_median = abs(skew) >= 1.0
                    fill_val = float(num_s.median()) if use_median else round(float(num_s.mean()), 4)
                    strategy = "median" if use_median else "mean"
                    suggestions.append({
                        "column": col,
                        "issue_type": "missing_numeric_values",
                        "risk_level": "requires_domain_review",
                        "affected_count": missing_count,
                        "missing_percentage": missing_pct,
                        "recommendation": (
                            f"Impute missing numeric values in '{col}' using {strategy} ({fill_val}) "
                            f"{'due to skewed distribution' if use_median else 'for symmetric distribution'}."
                        ),
                        "before_after_examples": [{"before": None, "after": fill_val}],
                    })
            elif inferred_type in {"categorical", "boolean"}:
                mode_val = str(non_empty.mode().iloc[0])
                suggestions.append({
                    "column": col,
                    "issue_type": "missing_categorical_values",
                    "risk_level": "requires_domain_review",
                    "affected_count": missing_count,
                    "missing_percentage": missing_pct,
                    "recommendation": (
                        f"Fill missing values in '{col}' either with an explicit 'Unknown' category "
                        f"or the mode ('{mode_val}')."
                    ),
                    "before_after_examples": [{"before": None, "after": "Unknown"}, {"before": None, "after": mode_val}],
                })

    return to_json_safe({
        "non_destructive_guarantee": True,
        **scan_meta,
        "suggestions_count": len(suggestions),
        "suggestions": suggestions,
    })


def preview_cleaning_transformation(
    df: pd.DataFrame,
    column: str,
    operation: str,
    replacement_value: Any = None,
    limit: int = 10,
) -> dict[str, Any]:
    """
    Simulate a non-destructive cleaning operation on a single column copy and return
    before/after row comparisons without modifying the stored DataFrame.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}
    col_err = validate_column(df, column)
    if col_err:
        return {"error": col_err}

    supported_ops = {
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
    }
    op = str(operation).lower().strip()
    if op not in supported_ops:
        return {
            "error": f"Unsupported operation '{operation}'. Supported operations: {sorted(list(supported_ops))}"
        }

    safe_limit = max(1, min(int(limit), 30))
    original = df[column].copy()
    cleaned, non_empty, _ = extract_clean_series(original)
    transformed = original.astype("string").copy()
    failed_conversions = 0

    if op == "trim_whitespace":
        transformed = transformed.str.strip()
    elif op == "lowercase":
        transformed = transformed.str.strip().str.lower()
    elif op == "uppercase":
        transformed = transformed.str.strip().str.upper()
    elif op == "titlecase":
        transformed = transformed.str.strip().str.title()
    elif op == "normalize_comma_decimal":
        transformed = transformed.str.strip().str.replace(",", ".", regex=False)
    elif op == "coerce_numeric":
        num_s = pd.to_numeric(cleaned, errors="coerce").astype("float64")
        failed_conversions = int((cleaned.notna() & num_s.isna()).sum())
        transformed = num_s
    elif op == "fill_missing_median":
        num_s = parse_numeric(non_empty).dropna()
        if num_s.empty:
            return {"error": f"Cannot compute median for non-numeric column '{column}'."}
        med = float(num_s.median())
        transformed = cleaned.fillna(str(med))
    elif op == "fill_missing_mean":
        num_s = parse_numeric(non_empty).dropna()
        if num_s.empty:
            return {"error": f"Cannot compute mean for non-numeric column '{column}'."}
        mean_val = round(float(num_s.mean()), 4)
        transformed = cleaned.fillna(str(mean_val))
    elif op == "fill_missing_mode":
        if non_empty.empty:
            return {"error": f"Cannot compute mode for empty column '{column}'."}
        mode_val = str(non_empty.mode().iloc[0])
        transformed = cleaned.fillna(mode_val)
    elif op == "fill_missing_constant":
        if replacement_value is None:
            return {"error": "'replacement_value' is required for 'fill_missing_constant'."}
        transformed = cleaned.fillna(str(replacement_value))
    elif op == "replace_placeholders_with_null":
        s_strip = transformed.str.strip()
        mask = s_strip.str.lower().isin(PLACEHOLDER_TOKENS)
        transformed = s_strip.mask(mask, pd.NA)

    before_list = original.tolist()
    after_list = transformed.tolist()
    changes: list[dict[str, Any]] = []
    changed_count = 0

    for idx, (b_val, a_val) in enumerate(zip(before_list, after_list)):
        b_safe = to_json_safe(b_val)
        a_safe = to_json_safe(a_val)
        if b_safe != a_safe:
            changed_count += 1
            if len(changes) < safe_limit:
                changes.append({
                    "row_index": int(df.index[idx]),
                    "before": b_safe,
                    "after": a_safe,
                })

    return to_json_safe({
        "non_destructive_guarantee": True,
        "column": column,
        "operation": op,
        "total_rows": len(df),
        "rows_changed_count": changed_count,
        "failed_conversions_count": failed_conversions,
        "before_after_sample": changes,
    })
