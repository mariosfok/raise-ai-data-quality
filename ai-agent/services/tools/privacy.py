"""Privacy and PII (Personally Identifiable Information) detection tools.

Designed for RAISE Suite datasets to warn researchers when personal data
(emails, phone numbers, IBANs, IP addresses, or personal identifier columns)
appears in a CSV before sharing or publishing.
"""

from __future__ import annotations

import re
from typing import Any

import pandas as pd

from .core import (
    build_column_scan_metadata,
    extract_clean_series,
    validate_columns,
    validate_dataframe,
)

# Regex patterns for high-confidence PII formats
PII_VALUE_PATTERNS: dict[str, re.Pattern[str]] = {
    "email": re.compile(r"^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$"),
    "ipv4": re.compile(
        r"^(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)$"
    ),
    # Matches international phones (+30 69..., +1-555-...) or 10-digit Greek numbers (69..., 2...)
    "phone": re.compile(
        r"^(?:\+\d{1,3}[\s.-]?\(?\d{1,4}\)?[\s.-]?\d{3,4}[\s.-]?\d{3,4}|(?:69\d{8}|2\d{9}))$"
    ),
    # Matches IBAN after removing spaces (2 country letters + 2 check digits + 11..30 alphanumeric)
    "iban": re.compile(r"^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$"),
}

# Single-word tokens in column names that strongly suggest personal data
PII_COLUMN_TOKENS = {
    "email",
    "phone",
    "mobile",
    "telephone",
    "surname",
    "lastname",
    "firstname",
    "fullname",
    "address",
    "street",
    "ssn",
    "afm",
    "amka",
    "passport",
    "iban",
    "dob",
}

# Multi-word phrases in normalized column names (spaces/hyphens converted to underscores)
PII_COLUMN_PHRASES = (
    "first_name",
    "last_name",
    "full_name",
    "patient_name",
    "user_name",
    "national_id",
    "date_of_birth",
    "birth_date",
    "phone_number",
    "credit_card",
)


def _column_name_suggests_pii(column_name: str) -> bool:
    """Return True if the column name itself hints at personally identifiable data."""
    normalized = re.sub(r"[^a-z0-9]+", "_", column_name.strip().lower()).strip("_")
    tokens = set(normalized.split("_"))

    if tokens & PII_COLUMN_TOKENS:
        return True
    return any(phrase in normalized for phrase in PII_COLUMN_PHRASES)


def _normalize_personal_data_flag(value: Any) -> str | None:
    """Normalize RDA maDMP personal_data values ('yes', 'no', 'unknown', booleans)."""
    if isinstance(value, bool):
        return "yes" if value else "no"
    if isinstance(value, str):
        cleaned = value.strip().lower()
        if cleaned in ("yes", "true"):
            return "yes"
        if cleaned in ("no", "false"):
            return "no"
        if cleaned == "unknown":
            return "unknown"
    return None


def _extract_declared_personal_data(
    schema: dict[str, Any] | None,
    metadata: dict[str, Any] | None,
) -> str | None:
    """Read `personal_data` declaration from an uploaded RDA/RAISE maDMP or metadata dict."""
    for doc in (schema, metadata):
        if not isinstance(doc, dict):
            continue

        # Top-level declaration
        direct = _normalize_personal_data_flag(doc.get("personal_data"))
        if direct is not None:
            return direct

        # Standard RDA maDMP path: dmp.dataset[*].personal_data
        dmp = doc.get("dmp")
        if isinstance(dmp, dict):
            datasets = dmp.get("dataset")
            if isinstance(datasets, list):
                for ds in datasets:
                    if isinstance(ds, dict):
                        flag = _normalize_personal_data_flag(ds.get("personal_data"))
                        if flag is not None:
                            return flag
    return None


def detect_pii(
    df: pd.DataFrame,
    columns: list[str] | None = None,
    schema: dict[str, Any] | None = None,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Scan columns for potential Personally Identifiable Information (PII)
    and cross-check findings against any uploaded maDMP `personal_data` declaration.

    Uses two complementary checks:
      1. Value-based regex matching (email, ipv4, phone, iban).
      2. Column-name heuristics for free-text identifiers (e.g. full_name, address, afm).
    """
    # Step 1: Validate that we received a usable DataFrame and valid column names
    err = validate_dataframe(df)
    if err:
        return {"error": err}

    target_cols, col_err = validate_columns(df, columns)
    if col_err:
        return {"error": col_err}

    scan_meta = build_column_scan_metadata(df, target_cols, columns)
    findings: list[dict[str, Any]] = []
    flagged_columns: set[str] = set()

    # Step 2: Inspect each target column
    for col in target_cols:
        _, non_empty, _ = extract_clean_series(df[col])
        if non_empty.empty:
            continue

        matched_by_pattern = False

        # Check each regex pattern against all non-empty values in this column
        for pii_type, pattern in PII_VALUE_PATTERNS.items():
            if pii_type == "iban":
                # IBANs are often written with spaces (e.g. "GR16 0110 ..."), so normalize first
                candidate_values = non_empty.str.replace(" ", "", regex=False).str.upper()
            else:
                candidate_values = non_empty

            mask = candidate_values.str.match(pattern, na=False)
            matches = non_empty[mask]

            if not matches.empty:
                matched_by_pattern = True
                flagged_columns.add(col)
                findings.append({
                    "column": col,
                    "pii_type": pii_type,
                    "detection_method": "pattern",
                    "count": int(len(matches)),
                    "percentage": round(len(matches) / len(df) * 100, 2),
                    # Cap row indices and examples to protect the LLM context window
                    "row_indices": [int(i) for i in matches.index.tolist()[:20]],
                    "examples": matches.head(5).tolist(),
                })

        # Fallback: if no regex matched, check whether the column name itself indicates PII
        if not matched_by_pattern and _column_name_suggests_pii(col):
            flagged_columns.add(col)
            findings.append({
                "column": col,
                "pii_type": "personal_identifier_column",
                "detection_method": "column_name",
                "count": int(len(non_empty)),
                "percentage": round(len(non_empty) / len(df) * 100, 2),
                "row_indices": [int(i) for i in non_empty.index.tolist()[:20]],
                "examples": non_empty.head(5).tolist(),
            })

    # Step 3: Cross-check actual PII findings against maDMP personal_data declaration
    declared_personal_data = _extract_declared_personal_data(schema, metadata)
    madmp_conflict: dict[str, Any] | None = None
    if declared_personal_data == "no" and len(findings) > 0:
        cols_list = sorted(flagged_columns)
        madmp_conflict = {
            "severity": "high",
            "issue": "madmp_personal_data_contradiction",
            "declared_in_madmp": "no",
            "detected_pii_columns": cols_list,
            "explanation": (
                "The uploaded maDMP declares personal_data='no', but potential PII "
                f"was detected in column(s): {', '.join(cols_list)}."
            ),
            "recommendation": (
                "Either anonymize/remove the detected PII columns before sharing, or update "
                "the maDMP declaration to personal_data='yes' with GDPR safeguards."
            ),
        }

    result: dict[str, Any] = {
        "pii_detected": len(findings) > 0,
        "flagged_columns_count": len(flagged_columns),
        "flagged_columns": sorted(flagged_columns),
        "findings": findings,
        "madmp_personal_data_declared": declared_personal_data,
        "madmp_compliance_conflict": madmp_conflict is not None,
        **scan_meta,
    }
    if madmp_conflict is not None:
        result["madmp_conflict"] = madmp_conflict
    return result
