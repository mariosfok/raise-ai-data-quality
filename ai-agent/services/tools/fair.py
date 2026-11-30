"""FAIR metadata & maDMP alignment checks for RAISE Suite datasets.

Verifies whether a dataset has core FAIR metadata fields (title, description,
license, contact/creator, keywords, units) and whether the columns documented
in the metadata/maDMP actually match the columns in the CSV file.
"""

from __future__ import annotations

from typing import Any

import pandas as pd

from .core import validate_dataframe

# Core FAIR fields and common key aliases found in metadata JSONs and RDA maDMPs
FAIR_FIELD_ALIASES: dict[str, tuple[str, ...]] = {
    "title": ("title", "name", "dataset_title"),
    "description": ("description", "abstract", "summary"),
    "keywords": ("keywords", "keyword", "tags", "subjects"),
    "license": ("license", "license_ref", "rights"),
    "contact_or_creator": ("contact", "creator", "authors", "contributor", "owner"),
    "units": ("units", "unit", "measurement_units"),
}


def _collect_nested_keys_and_values(obj: Any, found: dict[str, Any]) -> None:
    """Recursively collect non-empty keys from a metadata or maDMP JSON object."""
    if isinstance(obj, dict):
        for key, value in obj.items():
            lower_key = str(key).strip().lower()
            if value not in (None, "", [], {}) and lower_key not in found:
                found[lower_key] = value
            _collect_nested_keys_and_values(value, found)
    elif isinstance(obj, list):
        for item in obj:
            _collect_nested_keys_and_values(item, found)


def _extract_documented_columns(
    metadata: dict[str, Any] | None,
    schema: dict[str, Any] | None,
) -> set[str]:
    """Extract column names documented in metadata.columns or maDMP payload_schema."""
    documented: set[str] = set()

    # 1. Check simple metadata JSONs (e.g. {"columns": {"Age": "..."}} or {"fields": [...]})
    for source in (metadata, schema):
        if not isinstance(source, dict):
            continue

        cols_block = source.get("columns") or source.get("fields")
        if isinstance(cols_block, dict):
            documented.update(str(k) for k in cols_block.keys())
        elif isinstance(cols_block, list):
            for item in cols_block:
                if isinstance(item, str):
                    documented.add(item)
                elif isinstance(item, dict) and item.get("name"):
                    documented.add(str(item["name"]))

        # 2. Check JSON Schema "properties" directly at top level
        if isinstance(source.get("properties"), dict):
            documented.update(str(k) for k in source["properties"].keys())

        # 3. Check RDA maDMP structure: dmp -> dataset[] -> (distribution[] ->) payload_schema -> properties
        dmp = source.get("dmp")
        if isinstance(dmp, dict) and isinstance(dmp.get("dataset"), list):
            for ds in dmp["dataset"]:
                if not isinstance(ds, dict):
                    continue
                payload = ds.get("payload_schema")
                if isinstance(payload, dict) and isinstance(payload.get("properties"), dict):
                    documented.update(str(k) for k in payload["properties"].keys())

                distributions = ds.get("distribution")
                if isinstance(distributions, list):
                    for dist in distributions:
                        if isinstance(dist, dict):
                            dist_schema = dist.get("payload_schema")
                            if isinstance(dist_schema, dict) and isinstance(dist_schema.get("properties"), dict):
                                documented.update(str(k) for k in dist_schema["properties"].keys())

    return documented


def check_fair_metadata(
    df: pd.DataFrame,
    metadata: dict[str, Any] | None = None,
    schema: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Check FAIR metadata completeness and CSV-to-metadata/maDMP column alignment."""
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    csv_columns = [str(c) for c in df.columns]
    csv_col_set = set(csv_columns)

    has_metadata = isinstance(metadata, dict) and len(metadata) > 0
    has_schema = isinstance(schema, dict) and len(schema) > 0

    # If neither metadata nor maDMP was uploaded, report clearly that FAIR docs are missing
    if not has_metadata and not has_schema:
        return {
            "metadata_present": False,
            "schema_present": False,
            "present_fair_fields": [],
            "missing_fair_fields": list(FAIR_FIELD_ALIASES.keys()),
            "undocumented_csv_columns": csv_columns,
            "documented_but_missing_in_csv": [],
            "issues": [
                {
                    "issue": "missing_fair_metadata",
                    "severity": "medium",
                    "explanation": (
                        "No metadata or maDMP JSON was provided for this dataset. "
                        "FAIR principles require descriptive metadata (title, description, license, units, column definitions)."
                    ),
                }
            ],
        }

    # Collect all non-empty keys across both metadata and schema/maDMP
    collected_keys: dict[str, Any] = {}
    if has_metadata:
        _collect_nested_keys_and_values(metadata, collected_keys)
    if has_schema:
        _collect_nested_keys_and_values(schema, collected_keys)

    present_fair_fields: list[str] = []
    missing_fair_fields: list[str] = []
    for fair_field, aliases in FAIR_FIELD_ALIASES.items():
        if any(alias in collected_keys for alias in aliases):
            present_fair_fields.append(fair_field)
        else:
            missing_fair_fields.append(fair_field)

    # Compare CSV columns against documented columns in metadata/maDMP
    documented_columns = _extract_documented_columns(metadata, schema)
    undocumented_csv_columns = sorted(csv_col_set - documented_columns)
    documented_but_missing_in_csv = sorted(documented_columns - csv_col_set)

    issues: list[dict[str, Any]] = []
    if missing_fair_fields:
        issues.append({
            "issue": "incomplete_fair_metadata",
            "severity": "low" if len(missing_fair_fields) <= 2 else "medium",
            "missing_fields": missing_fair_fields,
            "explanation": f"Missing recommended FAIR metadata fields: {', '.join(missing_fair_fields)}.",
        })
    if undocumented_csv_columns:
        issues.append({
            "issue": "undocumented_csv_columns",
            "severity": "medium",
            "columns": undocumented_csv_columns,
            "explanation": (
                f"{len(undocumented_csv_columns)} CSV column(s) are not documented in metadata or maDMP: "
                f"{', '.join(undocumented_csv_columns)}."
            ),
        })
    if documented_but_missing_in_csv:
        issues.append({
            "issue": "documented_columns_missing_from_csv",
            "severity": "high",
            "columns": documented_but_missing_in_csv,
            "explanation": (
                f"{len(documented_but_missing_in_csv)} column(s) documented in metadata/maDMP do not exist in the CSV: "
                f"{', '.join(documented_but_missing_in_csv)}."
            ),
        })

    return {
        "metadata_present": has_metadata,
        "schema_present": has_schema,
        "present_fair_fields": present_fair_fields,
        "missing_fair_fields": missing_fair_fields,
        "documented_columns_count": len(documented_columns),
        "undocumented_csv_columns": undocumented_csv_columns,
        "documented_but_missing_in_csv": documented_but_missing_in_csv,
        "issues": issues,
    }
