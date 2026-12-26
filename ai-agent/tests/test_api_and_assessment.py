"""API tests for FastAPI endpoints (without calling a real LM Studio server)."""

from __future__ import annotations

import asyncio
import json
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

import httpx
from fastapi.testclient import TestClient
from openai import RateLimitError, UnprocessableEntityError

import main
from config import settings
from services.assessment import request_report
from services.llm_client import build_context_messages
from services.session_store import SessionStore
from services.tools import ANALYSIS_TOOLS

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


def test_build_context_messages_merges_into_single_system_message(monkeypatch):
    # Enable /no_think (local Qwen3 mode) and verify all sections are merged into one system message
    monkeypatch.setattr(settings, "llm_append_no_think", True)
    messages_qwen = build_context_messages(
        "Base system rules.",
        dataset_profile={"filename": "sample.csv", "rowCount": 2, "columnCount": 1, "columns": []},
        metadata={"title": "Sample dataset"},
        schema_definition={"properties": {}},
        last_assessment={"findings": [{"id": "F1", "dimension": "completeness", "column": "age"}]},
    )
    assert len(messages_qwen) == 1
    assert messages_qwen[0]["role"] == "system"
    content = messages_qwen[0]["content"]
    assert "Base system rules." in content
    assert "Dataset profile:" in content
    assert "Uploaded dataset metadata" in content
    assert "formal schema / maDMP" in content
    assert "last autonomous assessment" in content
    assert content.endswith("/no_think")

    # Disable /no_think (cloud Gemini/Llama mode) and verify directive is omitted
    monkeypatch.setattr(settings, "llm_append_no_think", False)
    messages_cloud = build_context_messages("Base system rules.")
    assert len(messages_cloud) == 1
    assert "/no_think" not in messages_cloud[0]["content"]


def test_request_report_falls_back_on_unprocessable_entity_error():
    fake_request = httpx.Request("POST", "https://example.com/v1/chat/completions")
    fake_response_422 = httpx.Response(422, request=fake_request)
    error_422 = UnprocessableEntityError(
        "json_schema unsupported", response=fake_response_422, body=None
    )
    fallback_completion = SimpleNamespace(
        choices=[SimpleNamespace(message=SimpleNamespace(content='{"summary": "ok", "findings": []}'))]
    )

    mock_create = AsyncMock(side_effect=[error_422, fallback_completion])
    with patch("services.assessment._create_completion", new=mock_create):
        # Run the coroutine synchronously via asyncio.run so pytest needs no async plugin
        raw = asyncio.run(request_report([{"role": "user", "content": "Report"}]))

    assert raw == '{"summary": "ok", "findings": []}'
    assert mock_create.await_count == 2


def test_assess_endpoint_maps_rate_limit_error_to_429():
    _reset_sessions()
    client.post(
        "/datasets",
        json={
            "session_id": "rl-1",
            "filename": "people.csv",
            "columns": ["id", "age"],
            "rows": [["1", "30"]],
        },
    )

    fake_request = httpx.Request("POST", "https://example.com/v1/chat/completions")
    fake_response_429 = httpx.Response(429, request=fake_request)
    rate_error = RateLimitError("Too many requests", response=fake_response_429, body=None)

    with patch("main.run_assessment", new=AsyncMock(side_effect=rate_error)):
        res = client.post("/assess/rl-1", json={})

    assert res.status_code == 429
    assert "rate limit" in res.json()["detail"].lower()


def test_analysis_tools_have_no_untyped_nested_object_parameters():
    """Guard against empty 'type': 'object' parameters rejected by strict APIs like Gemini."""
    def _check_schema(node: dict, path: str) -> None:
        if node.get("type") == "object":
            # A tool's top-level parameters may have an empty properties dict ({}),
            # which OpenAI/Gemini allow for parameterless tools. Nested object params
            # must declare a 'properties' dict.
            assert isinstance(node.get("properties"), dict), f"Missing 'properties' dict at {path}"
            for prop_name, prop_schema in node["properties"].items():
                if isinstance(prop_schema, dict):
                    _check_schema(prop_schema, f"{path}.{prop_name}")

    for tool in ANALYSIS_TOOLS:
        fn = tool["function"]
        _check_schema(fn["parameters"], fn["name"])


def test_assess_and_chat_map_llm_timeout_to_504():
    _reset_sessions()
    client.post(
        "/datasets",
        json={
            "session_id": "to-1",
            "filename": "people.csv",
            "columns": ["id", "age"],
            "rows": [["1", "30"]],
        },
    )

    # Simulate the whole assessment workflow exceeding request_timeout_seconds
    with patch("main.run_assessment", new=AsyncMock(side_effect=asyncio.TimeoutError())):
        assess_res = client.post("/assess/to-1", json={})

    assert assess_res.status_code == 504
    assert "timed out" in assess_res.json()["detail"].lower()

    # Simulate the interactive chat workflow timing out
    with patch("main.ask_llm", new=AsyncMock(side_effect=asyncio.TimeoutError())):
        chat_res = client.post(
            "/chat",
            json={"session_id": "to-1", "question": "Summarize the dataset."},
        )

    assert chat_res.status_code == 504
    assert "timed out" in chat_res.json()["detail"].lower()


def test_raw_csv_upload_rejects_invalid_and_oversized_files(monkeypatch):
    _reset_sessions()

    # 1. Reject non-CSV extensions
    bad_ext = client.post(
        "/datasets/upload",
        data={"session_id": "bad-ext"},
        files={"file": ("notes.txt", b"hello world", "text/plain")},
    )
    assert bad_ext.status_code == 400
    assert "csv" in bad_ext.json()["detail"].lower()

    # 2. Reject empty CSV files
    empty_res = client.post(
        "/datasets/upload",
        data={"session_id": "empty-1"},
        files={"file": ("empty.csv", b"", "text/csv")},
    )
    assert empty_res.status_code == 400
    assert "empty" in empty_res.json()["detail"].lower()

    # 3. Reject malformed metadata JSON
    bad_meta = client.post(
        "/datasets/upload",
        data={"session_id": "bad-meta", "metadata_json": "{not-json"},
        files={"file": ("people.csv", b"id,age\n1,30\n", "text/csv")},
    )
    assert bad_meta.status_code == 400
    assert "invalid json" in bad_meta.json()["detail"].lower()

    # 4. Temporarily lower upload limit to 1 MB and verify HTTP 413 rejection
    monkeypatch.setattr(settings, "max_upload_mb", 1)
    oversized_csv = b"id,age\n" + (b"1,30\n" * 220000)
    big_res = client.post(
        "/datasets/upload",
        data={"session_id": "big-1"},
        files={"file": ("big.csv", oversized_csv, "text/csv")},
    )
    assert big_res.status_code == 413
    assert "limit" in big_res.json()["detail"].lower()


def test_assess_endpoint_rejects_hallucinated_findings_and_downgrades_unverified_rows():
    _reset_sessions()
    client.post(
        "/datasets",
        json={
            "session_id": "ver-1",
            "filename": "clean.csv",
            "columns": ["id", "age"],
            "rows": [["1", "30"], ["2", "25"]],
        },
    )

    # Return 3 flawed LLM findings to verify how the verification gate handles each case
    flawed_report = json.dumps({
        "summary": "Mixed quality findings.",
        "findings": [
            {
                "dimension": "validity",
                "column": "ghost_col",
                "issue": "Hallucinated column issue",
                "severity": "high",
                "rows": [1],
                "evidence": ["30"],
                "explanation": "Column does not exist.",
                "recommendation": "Ignore.",
                "source_tool": "query_rows",
            },
            {
                "dimension": "plausibility",
                "column": "age",
                "issue": "Out of bounds row reference",
                "severity": "medium",
                "rows": [999],
                "evidence": ["999"],
                "explanation": "Row 999 does not exist.",
                "recommendation": "Check rows.",
                "source_tool": "detect_numeric_outliers",
            },
            {
                "dimension": "plausibility",
                "column": "age",
                "issue": "Fabricated evidence value",
                "severity": "medium",
                "rows": [1],
                "evidence": ["999"],
                "explanation": "Claims row 1 has 999 instead of 30.",
                "recommendation": "Verify cell value.",
                "source_tool": "detect_numeric_outliers",
            },
        ],
    })

    with (
        patch("services.assessment.run_tool_loop", new=AsyncMock(return_value="notes")),
        patch("services.assessment.request_report", new=AsyncMock(return_value=flawed_report)),
    ):
        res = client.post("/assess/ver-1", json={})

    assert res.status_code == 200
    body = res.json()
    assert len(body["rejected_findings"]) == 1
    assert "ghost_col" in body["rejected_findings"][0]["reason"]
    assert body["verification_counts"] == {"verified": 0, "rows_only": 1, "unverified": 1}

    findings_by_issue = {f["issue"]: f for f in body["findings"]}
    assert findings_by_issue["Out of bounds row reference"]["verification"] == "unverified"
    assert findings_by_issue["Out of bounds row reference"]["rows"] == []
    assert findings_by_issue["Out of bounds row reference"]["ignored_invalid_rows"] == 1
    assert findings_by_issue["Fabricated evidence value"]["verification"] == "rows_only"


def test_suggest_schema_batches_wide_datasets_and_compacts_samples():
    from services.schema_suggester import suggest_schema

    long_note = "A" * 300
    columns = []
    summary = []
    for i in range(25):
        col_name = f"col_{i}"
        columns.append({
            "name": col_name,
            "inferredType": "string",
            "totalRows": 10,
            "emptyCount": 0,
            "distinctCount": 10,
            "missingPercentage": 0.0,
            "sampleValues": [long_note if i == 0 else f"val_{i}"],
            # Large valueCounts map should be stripped before building the prompt
            "valueCounts": {f"k_{j}": j for j in range(200)},
        })
        summary.append({
            "column": col_name,
            "topValues": [{"value": long_note if i == 0 else f"val_{i}", "count": 1}],
        })

    async def fake_completion(messages, **extra):
        prompt_text = messages[0]["content"]
        # Long sample values must be truncated and bulky valueCounts omitted
        assert long_note not in prompt_text
        assert "valueCounts" not in prompt_text
        marker = "Column profile: "
        profile_part = prompt_text.split(marker, 1)[1].split("\nMost frequent values:", 1)[0]
        batch_cols = json.loads(profile_part)["columns"]
        fields = [
            {
                "column": col["name"],
                "type": "string",
                "format": None,
                "enum": [],
                "minimum": None,
                "maximum": None,
                "pattern": None,
                "required": False,
                "description": "Test column.",
                "rationale": "Inferred from profile.",
            }
            for col in batch_cols
        ]
        return SimpleNamespace(
            choices=[SimpleNamespace(message=SimpleNamespace(content=json.dumps({"fields": fields})))]
        )

    mock_create = AsyncMock(side_effect=fake_completion)
    with patch("services.schema_suggester._create_completion", new=mock_create):
        result = asyncio.run(
            suggest_schema(
                profile_json=json.dumps({"columns": columns}),
                summary_json=json.dumps(summary),
            )
        )

    # 25 columns with batch size 10 -> 3 LLM calls (10 + 10 + 5)
    assert mock_create.await_count == 3
    assert len(result["fields"]) == 25
    assert result["fields"][0]["column"] == "col_0"
    assert result["fields"][-1]["column"] == "col_24"


def test_format_profile_summary_truncates_wide_datasets_and_long_samples():
    from services.llm_client import _format_profile_summary

    long_sample = "X" * 300
    profile = {
        "filename": "countries.csv",
        "rowCount": 200,
        "columnCount": 31,
        "columns": [
            {
                "name": f"col_{i}",
                "inferredType": "string",
                "distinctCount": 10,
                "emptyCount": 0,
                "sampleValues": [long_sample],
            }
            for i in range(31)
        ],
    }

    summary = _format_profile_summary(profile, max_chars=1500)
    assert long_sample not in summary
    assert "wide dataset" in summary.lower()
    assert len(summary) <= 1600


def test_trim_messages_to_budget_compacts_old_tools_and_keeps_valid_order():
    from services.llm_client import _message_chars, trim_messages_to_budget

    msgs = [
        {"role": "system", "content": "System rules."},
        {"role": "user", "content": "Check this dataset."},
        {
            "role": "assistant",
            "tool_calls": [{"id": "t1", "type": "function", "function": {"name": "a", "arguments": "{}"}}],
        },
        {"role": "tool", "tool_call_id": "t1", "content": "A" * 4000},
        {
            "role": "assistant",
            "tool_calls": [{"id": "t2", "type": "function", "function": {"name": "b", "arguments": "{}"}}],
        },
        {"role": "tool", "tool_call_id": "t2", "content": "B" * 4000},
        {"role": "user", "content": "final question"},
    ]

    trimmed = trim_messages_to_budget(msgs, max_chars=2500)
    total = sum(_message_chars(m) for m in trimmed)
    assert total <= 2600
    assert trimmed[0]["role"] == "system"
    assert trimmed[-1]["content"] == "final question"

    # Verify no orphaned tool message exists after trimming
    for idx, msg in enumerate(trimmed):
        if msg.get("role") == "tool":
            assert idx > 0
            prev = trimmed[idx - 1]
            assert prev.get("role") == "tool" or (
                prev.get("role") == "assistant" and bool(prev.get("tool_calls"))
            )


def test_summarize_baseline_compacts_clean_tools_and_respects_budget():
    from services.assessment import _summarize_baseline_for_prompt

    baseline = {
        "detect_duplicates": {"redundant_duplicate_rows": 0, "duplicate_groups_sample": []},
        "detect_pii": {"pii_detected": False, "flagged_columns": []},
        "check_temporal_consistency": {"temporal_issues_found": False, "issues": []},
        "assess_data_quality": {"details": "Z" * 10000},
    }

    summary = _summarize_baseline_for_prompt(baseline, max_total_chars=2500)
    assert "OK (0 duplicate rows)." in summary
    assert "OK (0 PII columns detected)." in summary
    assert "OK (0 temporal issues)." in summary
    assert len(summary) <= 2600






