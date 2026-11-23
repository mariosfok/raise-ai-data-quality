
import pandas as pd


def dataset_overview(df: pd.DataFrame) -> dict:
    return {
        "row_count": len(df),
        "column_count": len(df.columns),
        "columns": df.columns.tolist(),
        "duplicate_rows": int(df.duplicated().sum()),
        "missing_values": int(df.isna().sum().sum())
    }


def column_statistics(df: pd.DataFrame, column: str) -> dict:
    if column not in df.columns:
        return {"error": f"Column '{column}' not found."}

    values = df[column].astype("string").str.strip()
    non_empty = values.replace("", pd.NA).dropna()

    numeric = pd.to_numeric(non_empty, errors="coerce")
    valid = numeric.dropna()

    result = {
        "column": column,
        "total_count": len(df),
        "missing_count": int(
            values.isna().sum() + values.eq("").sum()
        ),
        "distinct_count": int(non_empty.nunique()),
        "numeric_count": int(valid.count()),
        "non_numeric_count": int(
            numeric.isna().sum()
        )
    }

    if not valid.empty:
        result["statistics"] = {
            "minimum": float(valid.min()),
            "maximum": float(valid.max()),
            "mean": float(valid.mean()),
            "median": float(valid.median()),
            "standard_deviation": float(valid.std())
        }

    return result


def value_counts(df: pd.DataFrame, column: str) -> dict:
    if column not in df.columns:
        return {"error": f"Column '{column}' not found."}

    counts = (
        df[column]
        .astype("string")
        .fillna("(missing)")
        .value_counts()
        .head(20)
    )

    return {
        "column": column,
        "values": {
            str(key): int(value)
            for key, value in counts.items()
        }
    }


def column_quality(df: pd.DataFrame, column: str) -> dict:
    if column not in df.columns:
        return {"error": f"Column '{column}' not found."}

    values = df[column].astype("string").str.strip()
    non_empty = values.replace("", pd.NA).dropna()

    numeric = pd.to_numeric(non_empty, errors="coerce")

    return {
        "column": column,
        "missing_count": int(
            values.isna().sum() + values.eq("").sum()
        ),
        "distinct_count": int(non_empty.nunique()),
        "repeated_values_count": int(
           len(non_empty) - non_empty.nunique()
        ),
        "non_numeric_values": {
            str(key): int(count)
            for key, count in
            non_empty[numeric.isna()].value_counts().head(20).items()
        } if numeric.notna().any() else {}
    }


def correlation(
    df: pd.DataFrame,
    column_a: str,
    column_b: str
) -> dict:
    if column_a not in df.columns or column_b not in df.columns:
        return {"error": "One or both columns were not found."}

    a = pd.to_numeric(df[column_a], errors="coerce")
    b = pd.to_numeric(df[column_b], errors="coerce")

    valid = pd.DataFrame({
        column_a: a,
        column_b: b
    }).dropna()

    if len(valid) < 2:
        return {"error": "Not enough numeric observations."}

    result = valid[column_a].corr(valid[column_b])

    if pd.isna(result):
        return {"error": "Correlation cannot be calculated."}

    return {
        "column_a": column_a,
        "column_b": column_b,
        "correlation": round(float(result), 4),
        "observations": len(valid)
    }

def dataset_quality_report(df: pd.DataFrame) -> dict:
    total_cells = len(df) * len(df.columns)

    # Συνολικές κενές τιμές
    missing_by_column = {}
    column_reports = []

    for column in df.columns:
        values = df[column].astype("string").str.strip()
        non_empty = values.replace("", pd.NA).dropna()

        missing_count = int(
            values.isna().sum() + values.eq("").sum()
        )

        missing_by_column[str(column)] = missing_count

        report = {
            "column": str(column),
            "missing_count": missing_count,
            "distinct_count": int(non_empty.nunique()),
            "duplicate_values": int(
                len(non_empty) - non_empty.nunique()
            )
        }

        # Έλεγχος ακραίων τιμών μόνο σε αριθμητικά δεδομένα
        numeric = pd.to_numeric(non_empty, errors="coerce").dropna()

        if len(numeric) >= 4:
            q1 = numeric.quantile(0.25)
            q3 = numeric.quantile(0.75)
            iqr = q3 - q1

            lower = q1 - 1.5 * iqr
            upper = q3 + 1.5 * iqr

            outliers = numeric[
                (numeric < lower) | (numeric > upper)
            ]

            report["outlier_count"] = int(len(outliers))
            report["outlier_values"] = [
                float(value) for value in outliers.head(20)
            ]

        column_reports.append(report)

    missing_total = sum(missing_by_column.values())

    return {
        "row_count": len(df),
        "column_count": len(df.columns),
        "total_cells": total_cells,
        "missing_cells": missing_total,
        "missing_percentage": (
            round(missing_total / total_cells * 100, 2)
            if total_cells > 0 else 0
        ),
        "duplicate_rows": int(df.duplicated().sum()),
        "columns": column_reports
    }

def detect_outliers(df: pd.DataFrame, column: str) -> dict:
    if column not in df.columns:
        return {"error": f"Column '{column}' not found."}

    values = pd.to_numeric(df[column], errors="coerce").dropna()

    if len(values) < 4:
        return {"error": "Not enough numeric values for IQR detection."}

    q1 = values.quantile(0.25)
    q3 = values.quantile(0.75)
    iqr = q3 - q1

    lower_bound = q1 - 1.5 * iqr
    upper_bound = q3 + 1.5 * iqr

    outliers = values[
        (values < lower_bound) | (values > upper_bound)
    ]

    return {
        "column": column,
        "method": "IQR",
        "lower_bound": float(lower_bound),
        "upper_bound": float(upper_bound),
        "outlier_count": int(len(outliers)),
        "outlier_values": [
            float(value) for value in outliers.head(50)
        ]
    }
    
    
