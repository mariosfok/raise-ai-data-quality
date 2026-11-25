from __future__ import annotations

import json
import re
from typing import Any

import pandas as pd

from .core import (
    BOOLEAN_FALSE_TOKENS,
    BOOLEAN_TRUE_TOKENS,
    COMMA_DECIMAL_PATTERN,
    PLACEHOLDER_TOKENS,
    build_column_scan_metadata,
    extract_clean_series,
    infer_column_type,
    parse_datetime,
    parse_numeric,
    to_json_safe,
    validate_columns,
    validate_dataframe,
)


def assess_data_quality(df: pd.DataFrame, columns: list[str] | None = None) -> dict[str, Any]:
    """
    Evaluate Completeness, Uniqueness, Validity, and Consistency across columns
    using factual metrics and evidence without inventing arbitrary quality scores.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    row_count = len(df)
    exact_duplicate_rows = int(df.duplicated().sum())

    completeness_issues: list[dict[str, Any]] = []
    uniqueness_notes: list[dict[str, Any]] = []
    validity_issues: list[dict[str, Any]] = []
    consistency_issues: list[dict[str, Any]] = []
    column_details: list[dict[str, Any]] = []

    for col in target_cols:
        series = df[col]
        cleaned, non_empty, whitespace_count = extract_clean_series(series)
        meta = infer_column_type(series)
        inferred_type = meta["inferred_type"]
        missing_count = meta["missing_count"]
        missing_pct = meta["missing_percentage"]
        distinct_count = meta["distinct_count"]
        non_missing_count = meta["non_missing_count"]

        col_report: dict[str, Any] = {
            "column": col,
            "inferred_type": inferred_type,
            "completeness": {
                "non_missing_count": non_missing_count,
                "missing_count": missing_count,
                "missing_percentage": missing_pct,
            },
            "uniqueness": {
                "distinct_count": distinct_count,
                "uniqueness_ratio": meta["uniqueness_ratio"],
                "is_candidate_unique_key": bool(missing_count == 0 and distinct_count == row_count and row_count > 0),
                "is_constant": bool(distinct_count == 1 and non_missing_count > 1),
            },
        }

        if missing_count > 0:
            missing_rows = [int(i) for i in df.index[cleaned.isna()].tolist()[:20]]
            completeness_issues.append({
                "column": col,
                "missing_count": missing_count,
                "missing_percentage": missing_pct,
                "row_indices": missing_rows,
            })

        if distinct_count == 1 and non_missing_count > 1:
            uniqueness_notes.append({
                "column": col,
                "issue": "constant_value_column",
                "single_value": str(non_empty.iloc[0]),
                "non_missing_count": non_missing_count,
            })

        if non_missing_count > 0:
            lowered = non_empty.str.lower()
            placeholders = non_empty[lowered.isin(PLACEHOLDER_TOKENS)]
            if not placeholders.empty:
                validity_issues.append({
                    "column": col,
                    "issue": "suspicious_placeholder_values",
                    "count": int(len(placeholders)),
                    "examples": dict(placeholders.value_counts().head(10)),
                    "row_indices": [int(i) for i in placeholders.index.tolist()[:20]],
                })

            if inferred_type in {"numeric", "mixed"}:
                num_s = parse_numeric(non_empty)
                invalid_num = non_empty[num_s.isna()]
                if not invalid_num.empty and num_s.notna().sum() > 0:
                    validity_issues.append({
                        "column": col,
                        "issue": "non_numeric_values_in_numeric_column",
                        "count": int(len(invalid_num)),
                        "examples": dict(invalid_num.value_counts().head(10)),
                        "row_indices": [int(i) for i in invalid_num.index.tolist()[:20]],
                    })

                comma_decimals = non_empty[non_empty.str.match(COMMA_DECIMAL_PATTERN, na=False)]
                if not comma_decimals.empty:
                    consistency_issues.append({
                        "column": col,
                        "issue": "comma_decimal_separator",
                        "count": int(len(comma_decimals)),
                        "examples": comma_decimals.head(5).tolist(),
                        "row_indices": [int(i) for i in comma_decimals.index.tolist()[:20]],
                    })

            if inferred_type == "datetime":
                dt_s = parse_datetime(non_empty)
                invalid_dt = non_empty[dt_s.isna()]
                if not invalid_dt.empty:
                    validity_issues.append({
                        "column": col,
                        "issue": "unparseable_datetime_values",
                        "count": int(len(invalid_dt)),
                        "examples": dict(invalid_dt.value_counts().head(10)),
                        "row_indices": [int(i) for i in invalid_dt.index.tolist()[:20]],
                    })

                has_dash = non_empty.str.contains("-", regex=False).any()
                has_slash = non_empty.str.contains("/", regex=False).any()
                if has_dash and has_slash:
                    consistency_issues.append({
                        "column": col,
                        "issue": "mixed_date_separators",
                        "details": "Both '-' and '/' date separators appear in this column.",
                        "examples": non_empty.drop_duplicates().head(6).tolist(),
                    })

            if whitespace_count > 0:
                consistency_issues.append({
                    "column": col,
                    "issue": "leading_or_trailing_whitespace",
                    "count": whitespace_count,
                })

            if inferred_type in {"categorical", "text", "boolean"}:
                case_groups: dict[str, set[str]] = {}
                for val in non_empty.unique():
                    key = str(val).lower()
                    case_groups.setdefault(key, set()).add(str(val))
                inconsistent_cases = [sorted(list(variants)) for variants in case_groups.values() if len(variants) > 1]
                if inconsistent_cases:
                    consistency_issues.append({
                        "column": col,
                        "issue": "inconsistent_capitalization",
                        "variant_groups_count": len(inconsistent_cases),
                        "examples": inconsistent_cases[:8],
                    })

        column_details.append(col_report)

    return to_json_safe({
        "row_count": row_count,
        **scan_meta,
        "exact_duplicate_rows": exact_duplicate_rows,
        "dimensions": {
            "completeness": {
                "columns_with_missing_count": len(completeness_issues),
                "details": completeness_issues,
            },
            "uniqueness": {
                "exact_duplicate_rows": exact_duplicate_rows,
                "constant_columns_and_notes": uniqueness_notes,
            },
            "validity": {
                "issues_count": len(validity_issues),
                "details": validity_issues,
            },
            "consistency": {
                "issues_count": len(consistency_issues),
                "details": consistency_issues,
            },
        },
        "columns": column_details,
    })


def detect_duplicates(
    df: pd.DataFrame,
    subset: list[str] | None = None,
    case_insensitive: bool = False,
    trim_whitespace: bool = True,
    limit: int = 15,
) -> dict[str, Any]:
    """
    Detect exact or normalized duplicate rows across ALL columns (when subset is None)
    or across a specified subset of key columns.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, subset, max_columns=None)
    if col_err:
        return {"error": col_err}

    safe_limit = max(1, min(int(limit), 50))
    working = pd.DataFrame(index=df.index)

    for col in target_cols:
        s = df[col].astype("string").fillna("<NA>")
        if trim_whitespace:
            s = s.str.strip()
        if case_insensitive:
            s = s.str.lower()
        working[col] = s

    dup_mask = working.duplicated(keep=False)
    total_dup_rows = int(dup_mask.sum())
    extra_dup_rows = int(working.duplicated(keep="first").sum())

    groups: list[dict[str, Any]] = []
    if total_dup_rows > 0:
        grouped = working[dup_mask].groupby(target_cols, dropna=False)
        for _, grp in grouped:
            if len(groups) >= safe_limit:
                break
            indices = [int(idx) for idx in grp.index.tolist()]
            sample_row = df.loc[indices[0], target_cols].to_dict()
            groups.append({
                "occurrence_count": len(indices),
                "row_indices": indices[:20],
                "values": sample_row,
            })

    return to_json_safe({
        "checked_columns": target_cols,
        "checked_columns_count": len(target_cols),
        "total_dataset_columns": len(df.columns),
        "full_row_check": subset is None,
        "columns_truncated": False,
        "normalization": {
            "trim_whitespace": bool(trim_whitespace),
            "case_insensitive": bool(case_insensitive),
        },
        "total_rows": len(df),
        "rows_involved_in_duplicates": total_dup_rows,
        "redundant_duplicate_rows": extra_dup_rows,
        "duplicate_groups_sample": groups,
    })


def _parse_subschema_dict(raw: Any, notes: list[str], label: str = "schema") -> dict[str, Any] | None:
    """Safely unwrap a nested schema object that may be a dict or a JSON-encoded string."""
    if isinstance(raw, dict):
        return raw
    if isinstance(raw, str) and raw.strip():
        try:
            parsed = json.loads(raw)
            if isinstance(parsed, dict):
                return parsed
            notes.append(f"Embedded {label} JSON did not decode to an object.")
        except json.JSONDecodeError as err:
            notes.append(f"Failed to parse embedded {label} JSON string: {err}")
    return None


def _extract_disallow_unexpected(spec: dict[str, Any]) -> bool:
    """
    Determine whether the schema explicitly forbids extra/unexpected columns.
    Following JSON Schema semantics, unexpected columns are permitted by default unless
    'additionalProperties: false' (or an explicit strict flag) is specified.
    """
    return bool(
        spec.get("additionalProperties") is False
        or spec.get("additional_properties") is False
        or spec.get("strict") is True
        or spec.get("allow_extra_columns") is False
        or spec.get("allow_unexpected_columns") is False
    )


def _normalize_schema_spec(
    schema: dict[str, Any],
) -> tuple[dict[str, dict[str, Any]], dict[str, Any], list[str]]:
    """
    Normalize custom column schemas, JSON Schema, Frictionless Table Schema,
    or RDA/RAISE maDMP structures (including dmp.dataset[].payload_schema)
    into a unified ({column_name: rules_dict}, schema_options, notes) tuple.
    """
    notes: list[str] = []
    col_rules: dict[str, dict[str, Any]] = {}
    schema_options: dict[str, Any] = {
        "disallow_unexpected": False,
    }

    if not isinstance(schema, dict):
        return {}, schema_options, ["Schema must be a dictionary."]

    # 1. RDA / RAISE maDMP format: {"dmp": {"dataset": [...]}}
    if "dmp" in schema and isinstance(schema["dmp"], dict):
        raw_datasets = schema["dmp"].get("dataset", [])
        if isinstance(raw_datasets, dict):
            datasets = [raw_datasets]
        elif isinstance(raw_datasets, list):
            datasets = [d for d in raw_datasets if isinstance(d, dict)]
        else:
            datasets = []

        if datasets:
            candidate_keys = ("payload_schema", "schema", "tableSchema", "columns", "fields", "properties")
            for ds in datasets:
                ds_title = ds.get("title", "unnamed")
                extracted_for_ds = False

                for candidate_key in candidate_keys:
                    if candidate_key not in ds:
                        continue

                    if candidate_key == "properties":
                        sub_rules, sub_opts, sub_notes = _normalize_schema_spec(ds)
                    elif candidate_key == "columns" and isinstance(ds["columns"], dict):
                        wrapper: dict[str, Any] = {"columns": ds["columns"]}
                        for opt_key in (
                            "additionalProperties",
                            "additional_properties",
                            "strict",
                            "allow_extra_columns",
                            "allow_unexpected_columns",
                        ):
                            if opt_key in ds:
                                wrapper[opt_key] = ds[opt_key]
                        sub_rules, sub_opts, sub_notes = _normalize_schema_spec(wrapper)
                    elif candidate_key == "fields" and isinstance(ds["fields"], list):
                        wrapper = {"fields": ds["fields"]}
                        for opt_key in (
                            "additionalProperties",
                            "additional_properties",
                            "strict",
                            "allow_extra_columns",
                            "allow_unexpected_columns",
                        ):
                            if opt_key in ds:
                                wrapper[opt_key] = ds[opt_key]
                        sub_rules, sub_opts, sub_notes = _normalize_schema_spec(wrapper)
                    else:
                        sub_obj = _parse_subschema_dict(ds[candidate_key], notes, label=candidate_key)
                        if sub_obj is None:
                            continue
                        sub_rules, sub_opts, sub_notes = _normalize_schema_spec(sub_obj)

                    if sub_rules:
                        notes.append(
                            f"Extracted '{candidate_key}' constraints from maDMP dataset: '{ds_title}'."
                        )
                        col_rules.update(sub_rules)
                        schema_options["disallow_unexpected"] = bool(
                            schema_options["disallow_unexpected"]
                            or _extract_disallow_unexpected(ds)
                            or sub_opts.get("disallow_unexpected", False)
                        )
                        notes.extend(sub_notes)
                        extracted_for_ds = True
                        break

                # Fallback: check distribution[].payload_schema / schema inside the maDMP dataset
                if not extracted_for_ds and isinstance(ds.get("distribution"), list):
                    for dist in ds["distribution"]:
                        if not isinstance(dist, dict):
                            continue
                        for dist_key in ("payload_schema", "schema", "tableSchema"):
                            if dist_key in dist:
                                sub_obj = _parse_subschema_dict(dist[dist_key], notes, label=dist_key)
                                if sub_obj is not None:
                                    sub_rules, sub_opts, sub_notes = _normalize_schema_spec(sub_obj)
                                    if sub_rules:
                                        notes.append(
                                            f"Extracted '{dist_key}' from distribution of maDMP dataset: '{ds_title}'."
                                        )
                                        col_rules.update(sub_rules)
                                        schema_options["disallow_unexpected"] = bool(
                                            schema_options["disallow_unexpected"]
                                            or _extract_disallow_unexpected(ds)
                                            or _extract_disallow_unexpected(dist)
                                            or sub_opts.get("disallow_unexpected", False)
                                        )
                                        notes.extend(sub_notes)
                                        extracted_for_ds = True
                                        break
                        if extracted_for_ds:
                            break

                if col_rules:
                    break

            if not col_rules:
                notes.append("maDMP object found, but no column-level field constraints were embedded.")
            return col_rules, schema_options, notes

    # 2. Top-level payload_schema wrapper: {"payload_schema": {...}}
    if "payload_schema" in schema and "properties" not in schema and "fields" not in schema:
        sub_obj = _parse_subschema_dict(schema["payload_schema"], notes, label="payload_schema")
        if sub_obj is not None:
            sub_rules, sub_opts, sub_notes = _normalize_schema_spec(sub_obj)
            schema_options["disallow_unexpected"] = bool(
                _extract_disallow_unexpected(schema) or sub_opts.get("disallow_unexpected", False)
            )
            return sub_rules, schema_options, notes + sub_notes

    # 3. Frictionless Table Schema: {"fields": [{"name": "...", "type": "...", "constraints": {...}}]}
    if "fields" in schema and isinstance(schema["fields"], list):
        schema_options["disallow_unexpected"] = _extract_disallow_unexpected(schema)
        for field in schema["fields"]:
            if isinstance(field, dict) and "name" in field:
                name = str(field["name"])
                constraints = field.get("constraints", {})
                rules = dict(constraints) if isinstance(constraints, dict) else {}
                if "type" in field:
                    rules["type"] = field["type"]
                if "format" in field:
                    rules["format"] = field["format"]
                rules["required"] = bool(rules.get("required") is True or field.get("required") is True)
                col_rules[name] = rules
        return col_rules, schema_options, notes

    # 4. JSON Schema: {"properties": {"col": {...}}, "required": ["col"]}
    if "properties" in schema and isinstance(schema["properties"], dict):
        schema_options["disallow_unexpected"] = _extract_disallow_unexpected(schema)
        raw_required = schema.get("required", [])
        req_set = {str(r) for r in raw_required} if isinstance(raw_required, list) else set()
        for name, prop in schema["properties"].items():
            if isinstance(prop, dict):
                rules = dict(prop)
                raw_type = rules.get("type")
                if isinstance(raw_type, list):
                    lowered_types = [str(t).lower() for t in raw_type]
                    if "null" in lowered_types:
                        rules.setdefault("nullable", True)
                    non_null = [str(t) for t in raw_type if str(t).lower() != "null"]
                    rules["type"] = non_null[0] if non_null else ""
                rules["required"] = bool(str(name) in req_set or prop.get("required") is True)
                col_rules[str(name)] = rules
        return col_rules, schema_options, notes

    # 5. Direct mapping: {"columns": {"col": {...}}} or flat {"col": {...}}
    schema_options["disallow_unexpected"] = _extract_disallow_unexpected(schema)
    source = schema.get("columns", schema)
    reserved_meta_keys = {
        "$schema",
        "title",
        "description",
        "type",
        "required",
        "additionalProperties",
        "additional_properties",
        "strict",
        "allow_extra_columns",
        "allow_unexpected_columns",
    }
    if isinstance(source, dict):
        for name, rules in source.items():
            if source is schema and str(name) in reserved_meta_keys:
                continue
            if isinstance(rules, dict):
                norm_rules = dict(rules)
                norm_rules["required"] = bool(norm_rules.get("required") is True)
                col_rules[str(name)] = norm_rules

    return col_rules, schema_options, notes


def validate_schema(df: pd.DataFrame, schema: dict[str, Any] | None = None) -> dict[str, Any]:
    """
    Validate the DataFrame against a schema definition or RAISE/RDA maDMP specification.
    Distinguishes required vs optional fields, clarifies when unexpected columns fail
    conformance, and validates types, nullability, min/max ranges, enums, regex, and uniqueness.
    """
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    if not schema:
        return {
            "error": (
                "No schema or maDMP specification was provided. "
                "Pass a 'schema' dictionary with expected column rules."
            )
        }

    col_rules, schema_options, notes = _normalize_schema_spec(schema)
    if not col_rules:
        return to_json_safe({
            "valid": False,
            "notes": notes,
            "error": "No column-level validation rules could be extracted from the provided schema.",
        })

    actual_cols = set(str(c) for c in df.columns)
    expected_cols = set(col_rules.keys())

    required_columns = sorted([col for col, rules in col_rules.items() if rules.get("required") is True])
    optional_columns = sorted([col for col, rules in col_rules.items() if rules.get("required") is not True])

    missing_required_columns = sorted([col for col in required_columns if col not in actual_cols])
    missing_optional_columns = sorted([col for col in optional_columns if col not in actual_cols])
    unexpected_columns = sorted(list(actual_cols - expected_cols))
    disallow_unexpected = bool(schema_options.get("disallow_unexpected", False))

    violations: list[dict[str, Any]] = []

    for col, rules in col_rules.items():
        if col not in df.columns:
            continue

        cleaned, non_empty, _ = extract_clean_series(df[col])
        missing_count = int(cleaned.isna().sum())

        if rules.get("required") is True and missing_count > 0:
            missing_idx = [int(i) for i in df.index[cleaned.isna()].tolist()[:15]]
            violations.append({
                "column": col,
                "rule": "required",
                "violation_count": missing_count,
                "sample_row_indices": missing_idx,
            })
        elif rules.get("nullable") is False and missing_count > 0:
            missing_idx = [int(i) for i in df.index[cleaned.isna()].tolist()[:15]]
            violations.append({
                "column": col,
                "rule": "nullable:false",
                "violation_count": missing_count,
                "sample_row_indices": missing_idx,
            })

        if non_empty.empty:
            continue

        expected_type = str(rules.get("type", "")).lower()
        fmt = str(rules.get("format", "")).lower()

        if expected_type in {"integer", "int", "number", "float", "numeric"}:
            num_s = parse_numeric(non_empty)
            bad_num = non_empty[num_s.isna()]
            if not bad_num.empty:
                violations.append({
                    "column": col,
                    "rule": f"type:{expected_type}",
                    "violation_count": int(len(bad_num)),
                    "sample_invalid_values": bad_num.head(10).tolist(),
                })
            valid_num = num_s.dropna()
            if expected_type in {"integer", "int"} and not valid_num.empty:
                non_int = valid_num[valid_num % 1 != 0]
                if not non_int.empty:
                    violations.append({
                        "column": col,
                        "rule": "type:integer",
                        "violation_count": int(len(non_int)),
                        "sample_invalid_values": non_int.head(10).tolist(),
                    })

            min_val = rules.get("min", rules.get("minimum"))
            max_val = rules.get("max", rules.get("maximum"))
            if min_val is not None and not valid_num.empty:
                below = valid_num[valid_num < float(min_val)]
                if not below.empty:
                    violations.append({
                        "column": col,
                        "rule": f"min:{min_val}",
                        "violation_count": int(len(below)),
                        "sample_invalid_values": below.head(10).tolist(),
                    })
            if max_val is not None and not valid_num.empty:
                above = valid_num[valid_num > float(max_val)]
                if not above.empty:
                    violations.append({
                        "column": col,
                        "rule": f"max:{max_val}",
                        "violation_count": int(len(above)),
                        "sample_invalid_values": above.head(10).tolist(),
                    })

        elif expected_type in {"datetime", "date"} or (expected_type == "string" and fmt in {"date", "date-time"}):
            dt_s = parse_datetime(non_empty)
            bad_dt = non_empty[dt_s.isna()]
            if not bad_dt.empty:
                violations.append({
                    "column": col,
                    "rule": f"type:{expected_type or fmt}",
                    "violation_count": int(len(bad_dt)),
                    "sample_invalid_values": bad_dt.head(10).tolist(),
                })

        elif expected_type in {"boolean", "bool"}:
            lowered = non_empty.str.lower()
            bad_bool = non_empty[~lowered.isin(BOOLEAN_TRUE_TOKENS | BOOLEAN_FALSE_TOKENS)]
            if not bad_bool.empty:
                violations.append({
                    "column": col,
                    "rule": f"type:{expected_type}",
                    "violation_count": int(len(bad_bool)),
                    "sample_invalid_values": bad_bool.head(10).tolist(),
                })

        min_len = rules.get("minLength", rules.get("min_length"))
        if min_len is not None:
            too_short = non_empty[non_empty.str.len() < int(min_len)]
            if not too_short.empty:
                violations.append({
                    "column": col,
                    "rule": f"minLength:{min_len}",
                    "violation_count": int(len(too_short)),
                    "sample_invalid_values": too_short.head(10).tolist(),
                })

        max_len = rules.get("maxLength", rules.get("max_length"))
        if max_len is not None:
            too_long = non_empty[non_empty.str.len() > int(max_len)]
            if not too_long.empty:
                violations.append({
                    "column": col,
                    "rule": f"maxLength:{max_len}",
                    "violation_count": int(len(too_long)),
                    "sample_invalid_values": too_long.head(10).tolist(),
                })

        allowed = rules.get("enum")
        if isinstance(allowed, list) and allowed:
            allowed_str = {str(v) for v in allowed}
            invalid_enum = non_empty[~non_empty.isin(allowed_str)]
            if not invalid_enum.empty:
                violations.append({
                    "column": col,
                    "rule": "enum",
                    "allowed_values": allowed[:25],
                    "violation_count": int(len(invalid_enum)),
                    "sample_invalid_values": invalid_enum.value_counts().head(10).to_dict(),
                })

        pattern = rules.get("pattern")
        if isinstance(pattern, str) and pattern:
            try:
                compiled = re.compile(pattern)
                matches = non_empty.apply(lambda x: bool(compiled.search(str(x))))
                invalid_pat = non_empty[~matches]
                if not invalid_pat.empty:
                    violations.append({
                        "column": col,
                        "rule": f"pattern:{pattern}",
                        "violation_count": int(len(invalid_pat)),
                        "sample_invalid_values": invalid_pat.head(10).tolist(),
                    })
            except re.error as regex_err:
                notes.append(f"Invalid regex pattern for column '{col}': {regex_err}")

        if rules.get("unique") is True:
            dup_count = int(non_empty.duplicated().sum())
            if dup_count > 0:
                violations.append({
                    "column": col,
                    "rule": "unique",
                    "violation_count": dup_count,
                    "sample_duplicate_values": non_empty[non_empty.duplicated()].unique()[:10].tolist(),
                })

    unexpected_violates = disallow_unexpected and len(unexpected_columns) > 0
    if unexpected_violates:
        notes.append(
            f"Schema disallows unexpected columns (additionalProperties=false); "
            f"unexpected columns present: {unexpected_columns}."
        )

    is_conformant = (
        len(missing_required_columns) == 0
        and len(violations) == 0
        and not unexpected_violates
    )

    return to_json_safe({
        "conformant": is_conformant,
        "expected_columns_count": len(expected_cols),
        "required_columns": required_columns,
        "optional_columns": optional_columns,
        "missing_required_columns": missing_required_columns,
        "missing_optional_columns": missing_optional_columns,
        "unexpected_columns": unexpected_columns,
        "allow_unexpected_columns": not disallow_unexpected,
        "rule_violations_count": len(violations),
        "violations": violations,
        "notes": notes,
    })
