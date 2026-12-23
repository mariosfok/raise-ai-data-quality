"""Unit tests for SessionStore, analysis tools, and verification logic."""

from __future__ import annotations

import time
import pandas as pd

from services.assessment import extract_baseline_findings, parse_report, verify_findings
from services.session_store import DatasetSession, SessionStore
from services.tools import execute_analysis_tool


def _sample_df() -> pd.DataFrame:
    df = pd.DataFrame(
        [
            ["1", "25", "Athens"],
            ["2", "", "athens"],
            ["3", "abc", "Thessaloniki"],
            ["4", "999", "Athens"],
            ["1", "25", "Athens"],
        ],
        columns=["id", "age", "city"],
    )
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)
    return df


def test_session_store_ttl_expiration():
    store = SessionStore(ttl_seconds=0.05)
    session = DatasetSession(session_id="s1", filename="a.csv", dataframe=_sample_df())
    store.add(session)
    assert store.get("s1") is not None

    time.sleep(0.08)
    assert store.get("s1") is None
    assert len(store) == 0


def test_assess_data_quality_does_not_flag_999_as_placeholder():
    result = execute_analysis_tool("assess_data_quality", {}, _sample_df())
    validity_details = result["dimensions"]["validity"]["details"]
    placeholder_issues = [d for d in validity_details if d["issue"] == "suspicious_placeholder_values"]
    assert placeholder_issues == []
    completeness = result["dimensions"]["completeness"]["details"]
    assert completeness[0]["row_indices"] == [2]


def test_query_rows_uses_one_based_indices():
    result = execute_analysis_tool(
        "query_rows",
        {"column": "age", "condition": "is_missing"},
        _sample_df(),
    )
    assert result["matching_rows_count"] == 1
    assert result["sample_rows"][0]["row_index"] == 2


def test_detect_duplicates_finds_exact_duplicate():
    result = execute_analysis_tool("detect_duplicates", {}, _sample_df())
    assert result["redundant_duplicate_rows"] == 1
    assert result["duplicate_groups_sample"][0]["row_indices"] == [1, 5]


def test_verify_findings_accepts_real_and_rejects_hallucinated_column():
    df = _sample_df()
    raw_findings = [
        {
            "dimension": "completeness",
            "column": "age",
            "issue": "Missing age",
            "severity": "medium",
            "rows": [2],
            "evidence": [""],
            "explanation": "Row 2 has empty age.",
            "source_tool": "query_rows",
        },
        {
            "dimension": "validity",
            "column": "non_existent_col",
            "issue": "Hallucinated issue",
            "severity": "high",
            "rows": [1],
            "evidence": ["x"],
            "explanation": "Fake.",
        },
    ]

    accepted, rejected = verify_findings(raw_findings, df)
    assert len(accepted) == 1
    assert accepted[0]["verification"] == "verified"
    assert len(rejected) == 1


def test_parse_report_strips_think_tags_and_fences():
    raw = '<think>thinking...</think>\n```json\n{"summary": "ok", "findings": []}\n```'
    parsed = parse_report(raw)
    assert parsed["summary"] == "ok"
    assert parsed["findings"] == []


def test_detect_pii_finds_patterns_and_column_names():
    df = pd.DataFrame({
        "age": ["25", "30"],
        "contact": ["maria@uom.edu.gr", "nikos@example.com"],
        "tel": ["6912345678", "+30 2310 891100"],
        "client_ip": ["192.168.1.10", "10.0.0.5"],
        "bank_account": ["GR16 0110 1250 0000 0001 2300 695", ""],
        "full_name": ["Maria Papadopoulou", "Nikos Georgiou"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    result = execute_analysis_tool("detect_pii", {}, df)
    assert result["pii_detected"] is True
    assert "age" not in result["flagged_columns"]

    types_by_col = {f["column"]: f["pii_type"] for f in result["findings"]}
    assert types_by_col["contact"] == "email"
    assert types_by_col["tel"] == "phone"
    assert types_by_col["client_ip"] == "ipv4"
    assert types_by_col["bank_account"] == "iban"
    assert types_by_col["full_name"] == "personal_identifier_column"


def test_detect_pii_clean_dataset_has_no_findings():
    df = pd.DataFrame({
        "sample_id": ["101", "102", "103"],
        "temperature": ["22.5", "23.1", "21.8"],
        "ph": ["7.0", "6.9", "7.1"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    result = execute_analysis_tool("detect_pii", {}, df)
    assert result["pii_detected"] is False
    assert result["flagged_columns_count"] == 0
    assert result["findings"] == []


def test_check_fair_metadata_detects_missing_fields_and_column_mismatch():
    df = pd.DataFrame({
        "Id": ["1", "2"],
        "Temperature": ["22.5", "23.1"],
        "ExtraCol": ["a", "b"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    metadata = {
        "title": "Lab Measurements",
        "description": "Temperature readings.",
        "units": "Celsius",
        "columns": {
            "Id": "Sample identifier",
            "Temperature": "Temperature in C",
            "GhostColumn": "Documented column that does not exist in CSV",
        },
    }

    result = execute_analysis_tool("check_fair_metadata", {}, df, session_metadata=metadata)
    assert result["metadata_present"] is True
    assert "title" in result["present_fair_fields"]
    assert "license" in result["missing_fair_fields"]
    assert result["undocumented_csv_columns"] == ["ExtraCol"]
    assert result["documented_but_missing_in_csv"] == ["GhostColumn"]


def test_check_fair_metadata_without_metadata_or_schema():
    df = pd.DataFrame({"a": ["1", "2"]})
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    result = execute_analysis_tool("check_fair_metadata", {}, df)
    assert result["metadata_present"] is False
    assert result["schema_present"] is False
    assert result["undocumented_csv_columns"] == ["a"]
    assert result["issues"][0]["issue"] == "missing_fair_metadata"


def test_check_temporal_consistency_detects_formats_future_and_inverted_ranges():
    df = pd.DataFrame({
        "start_date": ["01/05/2024", "2024-06-15", "2024-07-10"],
        "end_date": ["2024-05-10", "2024-05-01", "2099-01-01"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    result = execute_analysis_tool("check_temporal_consistency", {}, df)
    assert result["temporal_issues_found"] is True
    issue_names = {item["issue"] for item in result["issues"]}
    assert "mixed_date_formats" in issue_names
    assert "implausible_or_future_dates" in issue_names
    assert "inverted_date_range" in issue_names


def test_check_temporal_consistency_clean_dates():
    df = pd.DataFrame({
        "start_date": ["2024-01-01", "2024-02-01"],
        "end_date": ["2024-01-15", "2024-02-20"],
        "value": ["10", "20"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    result = execute_analysis_tool("check_temporal_consistency", {}, df)
    assert result["temporal_issues_found"] is False
    assert result["issues"] == []


def test_verify_findings_tags_origin_and_deduplicates_overlapping_rows():
    df = pd.DataFrame({
        "age": ["25", "", "999"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    raw_findings = [
        {
            "dimension": "completeness",
            "column": "age",
            "issue": "Missing age value",
            "severity": "medium",
            "rows": [2],
            "evidence": [""],
            "explanation": "Row 2 is empty.",
            "source_tool": "assess_data_quality",
        },
        {
            # Reworded duplicate for the exact same (dimension, column, row)
            "dimension": "completeness",
            "column": "age",
            "issue": "Empty cell in age column",
            "severity": "low",
            "rows": [2],
            "evidence": [""],
            "explanation": "Row 2 has no value.",
            "source_tool": "assess_data_quality",
        },
        {
            "dimension": "plausibility",
            "column": "age",
            "issue": "Unrealistic age value",
            "severity": "high",
            "rows": [3],
            "evidence": ["999"],
            "explanation": "Age 999 is implausible.",
            "source_tool": "detect_numeric_outliers",
        },
    ]

    accepted, rejected = verify_findings(raw_findings, df)
    assert len(accepted) == 2
    assert accepted[0]["origin"] == "deterministic_tool"
    assert accepted[1]["origin"] == "ai_semantic"
    assert len(rejected) == 1
    assert "overlapping rows" in rejected[0]["reason"]


def test_verify_findings_rejects_false_uniqueness_on_non_duplicated_outlier():
    df = pd.DataFrame({
        "SepalWidthCm": ["3.1", "3.6", "3.1", "43"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    raw_findings = [
        {
            # Outlier 43 appears only once -> must NOT be accepted as a uniqueness issue
            "dimension": "uniqueness",
            "column": "SepalWidthCm",
            "issue": "Duplicate Sepal Width Values",
            "severity": "medium",
            "rows": [4],
            "evidence": ["43"],
            "explanation": "Uniqueness ratio is 0.75.",
            "source_tool": "assess_data_quality",
        }
    ]

    accepted, rejected = verify_findings(raw_findings, df)
    assert accepted == []
    assert len(rejected) == 1
    assert "not duplicated" in rejected[0]["reason"]


def test_detect_pii_flags_madmp_personal_data_contradiction():
    df = pd.DataFrame({
        "id": ["1", "2"],
        "email": ["alice@example.com", "bob@example.org"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    madmp_no = {
        "dmp": {
            "title": "Clinical Trial DMP",
            "dataset": [{"title": "Patients", "personal_data": "no"}],
        }
    }
    res_conflict = execute_analysis_tool("detect_pii", {}, df, session_schema=madmp_no)
    assert res_conflict["pii_detected"] is True
    assert res_conflict["madmp_personal_data_declared"] == "no"
    assert res_conflict["madmp_compliance_conflict"] is True
    assert res_conflict["madmp_conflict"]["issue"] == "madmp_personal_data_contradiction"
    assert res_conflict["madmp_conflict"]["severity"] == "high"

    madmp_yes = {
        "dmp": {
            "title": "Clinical Trial DMP",
            "dataset": [{"title": "Patients", "personal_data": "yes"}],
        }
    }
    res_ok = execute_analysis_tool("detect_pii", {}, df, session_schema=madmp_yes)
    assert res_ok["pii_detected"] is True
    assert res_ok["madmp_personal_data_declared"] == "yes"
    assert res_ok["madmp_compliance_conflict"] is False
    assert "madmp_conflict" not in res_ok


def test_extract_baseline_findings_recovers_omitted_duplicates_dates_and_pii():
    df = pd.DataFrame({
        "patient_id": ["P001", "P002", "P002", "P004"],
        "age": ["45", "38", "38", ""],
        "admission_date": ["2024-03-01", "2024-03-10", "2024-03-10", "2024-03-12"],
        "discharge_date": ["2024-03-05", "2024-03-07", "2024-03-07", "2024-03-15"],
        "contact_email": [
            "a@clinic.org", "b@clinic.org", "b@clinic.org", "d@clinic.org",
        ],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    baseline = {
        "detect_duplicates": execute_analysis_tool("detect_duplicates", {}, df),
        "check_temporal_consistency": execute_analysis_tool("check_temporal_consistency", {}, df),
        "detect_pii": execute_analysis_tool("detect_pii", {}, df),
        "assess_data_quality": execute_analysis_tool("assess_data_quality", {}, df),
    }

    # Even if the LLM omitted everything, deterministic baseline findings recover all 4 issues
    extras = extract_baseline_findings(baseline, existing_findings=[])
    accepted, rejected = verify_findings(extras, df)
    dims = {f["dimension"] for f in accepted}
    assert {"uniqueness", "consistency", "privacy", "completeness"} <= dims
    assert all(f["verification"] == "verified" for f in accepted)
    assert rejected == []

    # If the LLM already reported uniqueness on rows [2, 3], it must NOT be duplicated
    llm_already_found = [{
        "dimension": "uniqueness",
        "column": "patient_id",
        "issue": "Duplicate patient_id P002",
        "severity": "high",
        "rows": [2, 3],
        "evidence": ["P002"],
        "explanation": "Duplicate record.",
        "source_tool": "detect_duplicates",
    }]
    extras_dedup = extract_baseline_findings(baseline, existing_findings=llm_already_found)
    assert all(f["dimension"] != "uniqueness" for f in extras_dedup)


def test_extract_baseline_findings_empty_on_clean_dataset():
    df = pd.DataFrame({
        "sensor_id": ["S01", "S02", "S03"],
        "temperature_c": ["21.5", "22.0", "21.8"],
        "recorded_date": ["2024-05-01", "2024-05-02", "2024-05-03"],
    })
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)

    baseline = {
        "detect_duplicates": execute_analysis_tool("detect_duplicates", {}, df),
        "check_temporal_consistency": execute_analysis_tool("check_temporal_consistency", {}, df),
        "detect_pii": execute_analysis_tool("detect_pii", {}, df),
        "assess_data_quality": execute_analysis_tool("assess_data_quality", {}, df),
    }

    assert extract_baseline_findings(baseline, existing_findings=[]) == []


def test_run_tool_loop_recovers_from_leaked_tool_call_tag():
    import asyncio
    from types import SimpleNamespace
    from unittest.mock import AsyncMock, patch
    from services.llm_client import run_tool_loop

    df = pd.DataFrame({"heart_rate_bpm": ["72", "350"]})
    df.index = pd.RangeIndex(start=1, stop=3)

    # First call leaks raw <tool_call> XML with no structured tool_calls;
    # recovery call returns a clean human-readable explanation.
    leaked = SimpleNamespace(
        choices=[SimpleNamespace(message=SimpleNamespace(
            tool_calls=None,
            content='<tool_call> {"name": "check_dataset_health", "arguments": {"columns": ["heart_rate_bpm"]}} </tool_call>',
        ))]
    )
    clean = SimpleNamespace(
        choices=[SimpleNamespace(message=SimpleNamespace(
            tool_calls=None,
            content="Row 2 has heart_rate_bpm = 350, which is an extreme outlier.",
        ))]
    )

    with patch("services.llm_client._create_completion", new=AsyncMock(side_effect=[leaked, clean])):
        answer = asyncio.run(
            run_tool_loop(
                [{"role": "user", "content": "Explain heart_rate_bpm outlier"}],
                df,
                session_schema=None,
                cache={},
                trace=[],
                max_iterations=3,
            )
        )

    assert "<tool_call>" not in answer
    assert "350" in answer


def test_extract_baseline_findings_skips_inverted_date_already_reported_as_validity():
    baseline = {
        "check_temporal_consistency": {
            "issues": [
                {
                    "issue": "inverted_date_range",
                    "column": "discharge_date",
                    "related_column": "admission_date",
                    "row_indices": [8],
                    "examples": ["2025-01-25 > 2025-01-19"],
                }
            ]
        }
    }
    # Simulate the LLM reporting the inverted date under 'validity' instead of 'consistency'
    existing_findings = [
        {
            "dimension": "validity",
            "column": "discharge_date",
            "issue": "Inverted date range",
            "rows": [8],
        }
    ]

    extras = extract_baseline_findings(baseline, existing_findings)
    assert extras == []


def test_verify_findings_handles_empty_issue_invalid_rows_and_mismatched_evidence():
    df = _sample_df()
    raw_findings = [
        {
            "dimension": "validity",
            "column": "age",
            "issue": "   ",
            "severity": "low",
            "rows": [1],
            "evidence": ["25"],
        },
        {
            "dimension": "plausibility",
            "column": "age",
            "issue": "Invalid row indices",
            "severity": "medium",
            "rows": [99, 100],
            "evidence": ["999"],
        },
        {
            "dimension": "plausibility",
            "column": "age",
            "issue": "Wrong evidence value",
            "severity": "medium",
            "rows": [1],
            "evidence": ["999"],
        },
    ]

    accepted, rejected = verify_findings(raw_findings, df)
    assert len(rejected) == 1
    assert rejected[0]["reason"] == "Empty issue description."
    assert len(accepted) == 2

    by_issue = {f["issue"]: f for f in accepted}
    # Invalid row indices are stripped, leaving no usable rows -> unverified
    assert by_issue["Invalid row indices"]["rows"] == []
    assert by_issue["Invalid row indices"]["verification"] == "unverified"
    assert by_issue["Invalid row indices"]["ignored_invalid_rows"] == 2
    # Row 1 exists, but actual age is "25" rather than "999" -> downgraded to rows_only
    assert by_issue["Wrong evidence value"]["verification"] == "rows_only"





