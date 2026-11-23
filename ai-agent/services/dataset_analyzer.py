
import pandas as pd


def analyze_dataset(df: pd.DataFrame) -> dict:
    analysis = {
        "row_count": len(df),
        "column_count": len(df.columns),
        "duplicate_rows": int(df.duplicated().sum()),
        "columns": []
    }

    for column in df.columns:
        values = df[column].astype("string").str.strip()
        non_empty = values.replace("", pd.NA).dropna()

        numeric_values = pd.to_numeric(
            non_empty,
            errors="coerce"
        )

        valid_numeric = numeric_values.dropna()
        invalid_numeric = non_empty[numeric_values.isna()]

        column_info = {
            "name": str(column),
            "missing_count": int(values.isna().sum() + values.eq("").sum()),
            "distinct_count": int(non_empty.nunique()),
            "sample_values": non_empty.head(5).tolist(),
            "top_values": {
                str(k): int(v)
                for k, v in non_empty.value_counts().head(8).items()
            }
        }

        if not valid_numeric.empty:
            column_info["numeric_statistics"] = {
                "valid_numeric_count": int(valid_numeric.count()),
                "minimum": float(valid_numeric.min()),
                "maximum": float(valid_numeric.max()),
                "mean": float(valid_numeric.mean()),
                "median": float(valid_numeric.median()),
                "standard_deviation": float(valid_numeric.std())
            }

        if not invalid_numeric.empty and not valid_numeric.empty:
            column_info["non_numeric_values"] = {
                str(k): int(v)
                for k, v in invalid_numeric.value_counts().head(10).items()
            }

        analysis["columns"].append(column_info)

    return analysis
