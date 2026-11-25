"""Unit tests for SessionStore, analysis tools, and verification logic."""

from __future__ import annotations

import time
import pandas as pd

from services.assessment import parse_report, verify_findings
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
