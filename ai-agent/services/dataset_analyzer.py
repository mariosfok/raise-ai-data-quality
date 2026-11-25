from typing import Any

import pandas as pd

from services.tools.core import (
    extract_clean_series,
    infer_column_type,
    parse_numeric,
    to_json_safe,
)


def analyze_dataset(df: pd.DataFrame) -> dict[str, Any]:
    analysis: dict[str, Any] = {
        "row_count": len(df),
        "column_count": len(df.columns),
        "duplicate_rows": int(df.duplicated().sum()),
        "columns": [],
    }

    for column in df.columns:
        _, non_empty, _ = extract_clean_series(df[column])
        meta = infer_column_type(df[column])

        valid_numeric = parse_numeric(non_empty).dropna()
        invalid_numeric = non_empty[parse_numeric(non_empty).isna()]

        column_info: dict[str, Any] = {
            "name": str(column),
            "inferred_type": meta["inferred_type"],
            "missing_count": meta["missing_count"],
            "distinct_count": meta["distinct_count"],
            "sample_values": non_empty.head(5).tolist(),
            "top_values": {
                str(k): int(v)
                for k, v in non_empty.value_counts().head(8).items()
            },
        }

        if not valid_numeric.empty:
            column_info["numeric_statistics"] = {
                "valid_numeric_count": int(valid_numeric.count()),
                "minimum": float(valid_numeric.min()),
                "maximum": float(valid_numeric.max()),
                "mean": float(valid_numeric.mean()),
                "median": float(valid_numeric.median()),
                "standard_deviation": float(valid_numeric.std()) if len(valid_numeric) >= 2 else None,
            }

        if not invalid_numeric.empty and not valid_numeric.empty:
            column_info["non_numeric_values"] = {
                str(k): int(v)
                for k, v in invalid_numeric.value_counts().head(10).items()
            }

        analysis["columns"].append(column_info)

    return to_json_safe(analysis)
