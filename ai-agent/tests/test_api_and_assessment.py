"""API tests for FastAPI endpoints (without calling a real LM Studio server)."""

from __future__ import annotations

import json
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient

import main
from services.session_store import SessionStore

client = TestClient(main.app)


def _reset_sessions():
    main.SESSIONS = SessionStore(ttl_seconds=3600)


def test_health_and_json_dataset_lifecycle():
    _reset_sessions()

    res = client.get("/health")
    assert res.status_code == 200
    assert res.json()["status"] == "healthy"

    upload = client.post(
        "/datasets",
        json={
            "session_id": "test-1",
            "filename": "people.csv",
            "columns": ["id", "age"],
            "rows": [["1", "30"], ["2", ""]],
        },
    )
    assert upload.status_code == 200
    assert upload.json()["row_count"] == 2

    info = client.get("/datasets/test-1")
    assert info.status_code == 200
    assert info.json()["columns"] == ["id", "age"]

    deleted = client.delete("/datasets/test-1")
    assert deleted.status_code == 200
    assert deleted.json()["deleted"] is True


def test_assess_endpoint_with_mocked_llm():
    _reset_sessions()

    client.post(
        "/datasets",
        json={
            "session_id": "assess-1",
            "filename": "people.csv",
            "columns": ["id", "age"],
            "rows": [["1", "30"], ["2", ""]],
        },
    )

    fake_report = json.dumps({
        "summary": "Found one missing value in age.",
        "findings": [
            {
                "dimension": "completeness",
                "column": "age",
                "issue": "Missing age value",
                "severity": "medium",
                "rows": [2],
                "evidence": [""],
                "explanation": "Row 2 has no age value.",
                "recommendation": "Fill or review row 2.",
                "source_tool": "assess_data_quality",
            }
        ],
    })

    with (
        patch("services.assessment.run_tool_loop", new=AsyncMock(return_value="notes")),
        patch("services.assessment.request_report", new=AsyncMock(return_value=fake_report)),
    ):
        res = client.post("/assess/assess-1", json={})

    assert res.status_code == 200
    body = res.json()
    assert body["row_count"] == 2
    assert len(body["findings"]) == 1
    assert body["findings"][0]["verification"] == "verified"
    assert len(body["tool_trace"]) >= 4  # baseline tools ran


def test_raw_csv_multipart_upload():
    _reset_sessions()

    csv_bytes = b"id,age\n1,30\n2,\n"
    res = client.post(
        "/datasets/upload",
        data={
            "session_id": "raw-1",
            "metadata_json": json.dumps({"title": "People Dataset"}),
        },
        files={"file": ("people.csv", csv_bytes, "text/csv")},
    )
    assert res.status_code == 200
    body = res.json()
    assert body["session_id"] == "raw-1"
    assert body["row_count"] == 2
    assert body["column_count"] == 2
    assert body["metadata_present"] is True

    info = client.get("/datasets/raw-1")
    assert info.status_code == 200
    assert info.json()["columns"] == ["id", "age"]


def test_schema_suggest_endpoint_with_mocked_llm():
    fake_schema = {
        "fields": [
            {
                "column": "age",
                "type": "integer",
                "format": None,
                "enum": [],
                "minimum": None,
                "maximum": None,
                "pattern": None,
                "required": False,
                "description": "Age in years",
                "rationale": "All observed values are whole numbers.",
            }
        ]
    }

    with patch("main.suggest_schema", new=AsyncMock(return_value=fake_schema)):
        res = client.post(
            "/schema/suggest",
            json={
                "profile_json": "{}",
                "summary_json": "{}",
                "dataset_title": "People",
                "dataset_description": "Test dataset",
            },
        )

    assert res.status_code == 200
    body = res.json()
    assert len(body["fields"]) == 1
    assert body["fields"][0]["column"] == "age"
    assert body["fields"][0]["type"] == "integer"


def test_raw_csv_upload_accepts_quoted_comma_headers_and_rejects_duplicates():
    _reset_sessions()

    # Valid CSV with a comma inside a quoted column name
    quoted_csv = b'"Last, First",Age\n"Doe, Jane",30\n'
    ok_res = client.post(
        "/datasets/upload",
        data={"session_id": "quoted-1"},
        files={"file": ("quoted.csv", quoted_csv, "text/csv")},
    )
    assert ok_res.status_code == 200
    assert ok_res.json()["column_count"] == 2

    info = client.get("/datasets/quoted-1")
    assert info.status_code == 200
    assert info.json()["columns"] == ["Last, First", "Age"]

    # Duplicate header must still be rejected with 400
    dup_csv = b"age,age\n10,20\n"
    bad_res = client.post(
        "/datasets/upload",
        data={"session_id": "dup-1"},
        files={"file": ("dup.csv", dup_csv, "text/csv")},
    )
    assert bad_res.status_code == 400
    assert "duplicate" in bad_res.json()["detail"].lower()



