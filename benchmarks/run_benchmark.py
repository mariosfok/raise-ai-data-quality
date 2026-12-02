"""Automated Ground-Truth Benchmark Runner for RAISE AI Data Quality.

Uses only the Python standard library (zero external dependencies).
Calls Spring Boot's /api/evaluation/run-agent (and optionally /api/evaluation/run
for Legacy comparison) across all datasets in benchmarks/ and writes:
  - benchmarks/results.json  (raw structured metrics)
  - benchmarks/REPORT.md     (thesis-ready Markdown comparison table)

Usage (from repo root, with Spring Boot on :8080, FastAPI on :8001, LM Studio on :1234):
    python benchmarks\\run_benchmark.py
    python benchmarks\\run_benchmark.py --include-legacy
"""

from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.request
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any

BENCHMARK_DIR = Path(__file__).resolve().parent
# Legacy /api/evaluation/run evaluates consistency & plausibility (AI-only),
# so it is directly comparable on semantic + clean control datasets.
LEGACY_COMPARABLE = {"01_iris_semantic", "04_clean_control"}


def _build_multipart_body(
    csv_path: Path,
    gt_text: str,
) -> tuple[bytes, str]:
    """Build a standard RFC 7578 multipart/form-data body using only stdlib."""
    boundary = f"----RaiseBenchmark{uuid.uuid4().hex}"
    csv_bytes = csv_path.read_bytes()
    gt_bytes = gt_text.encode("utf-8")

    parts = [
        (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="dataset"; filename="{csv_path.name}"\r\n'
            f"Content-Type: text/csv\r\n\r\n"
        ).encode("utf-8")
        + csv_bytes
        + b"\r\n",
        (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="groundTruth"; filename="groundTruth.json"\r\n'
            f"Content-Type: application/json\r\n\r\n"
        ).encode("utf-8")
        + gt_bytes
        + b"\r\n",
        f"--{boundary}--\r\n".encode("utf-8"),
    ]
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def run_single(
    base_url: str,
    endpoint: str,
    csv_path: Path,
    gt_path: Path,
    timeout: float,
) -> dict[str, Any]:
    gt_text = gt_path.read_text(encoding="utf-8")
    body, content_type = _build_multipart_body(csv_path, gt_text)
    url = base_url.rstrip("/") + endpoint
    request = urllib.request.Request(
        url,
        data=body,
        headers={"Content-Type": content_type},
        method="POST",
    )

    try:
        with urllib.request.urlopen(request, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw)
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {error.code}: {detail}") from error


def format_markdown_report(results: list[dict[str, Any]], base_url: str) -> str:
    lines = [
        "# RAISE AI Data Quality — Evaluation Benchmark Report",
        "",
        f"- **Generated:** {datetime.now().strftime('%Y-%m-%d %H:%M:%S')}",
        f"- **Target Backend:** `{base_url}`",
        "",
        "| Dataset | Pipeline | Expected | Predicted | TP | FP | FN | Precision | Recall | F1 | Time (s) |",
        "| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]

    for row in results:
        if "error" in row:
            lines.append(
                f"| `{row['dataset']}` | {row['pipeline']} | — | — | — | — | — | ERROR | — | — | — |"
            )
            continue
        m = row["metrics"]
        expected = m["truePositives"] + m["falseNegatives"]
        sec = round(row["executionTimeMs"] / 1000.0, 2)
        predicted = row.get("totalPredictedFindings", m["truePositives"] + m["falsePositives"])
        lines.append(
            f"| `{row['dataset']}` | {row['pipeline']} | {expected} | {predicted} "
            f"| {m['truePositives']} | {m['falsePositives']} | {m['falseNegatives']} "
            f"| {m['precision']:.2f} | {m['recall']:.2f} | **{m['f1Score']:.2f}** | {sec:.2f}s |"
        )

    lines.append("")
    lines.append(
        "> Note: `04_clean_control` is a negative control dataset (`expected = 0`) "
        "used to measure False Positives."
    )
    return "\n".join(lines) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Run RAISE Ground-Truth evaluation benchmarks.")
    parser.add_argument("--base-url", default="http://localhost:8080", help="Spring Boot base URL")
    parser.add_argument(
        "--include-legacy",
        action="store_true",
        help="Also run /api/evaluation/run (legacy pipeline) on comparable datasets",
    )
    parser.add_argument("--timeout", type=float, default=320.0, help="HTTP timeout per dataset (seconds)")
    args = parser.parse_args()

    csv_files = sorted(BENCHMARK_DIR.glob("*.csv"))
    if not csv_files:
        print("No benchmark CSV files found in benchmarks/.", file=sys.stderr)
        return 1

    all_results: list[dict[str, Any]] = []

    for csv_path in csv_files:
        name = csv_path.stem
        gt_path = BENCHMARK_DIR / f"{name}.gt.json"
        if not gt_path.exists():
            print(f"Skipping {name}: missing {gt_path.name}")
            continue

        pipelines: list[tuple[str, str]] = [("Python AI Agent", "/api/evaluation/run-agent")]
        if args.include_legacy and name in LEGACY_COMPARABLE:
            pipelines.insert(0, ("Legacy Java+LLM", "/api/evaluation/run"))

        for label, endpoint in pipelines:
            print(f"Running [{label}] on {name} ...", flush=True)
            try:
                data = run_single(args.base_url, endpoint, csv_path, gt_path, args.timeout)
                data["dataset"] = name
                data["pipeline"] = label
                all_results.append(data)
                m = data["metrics"]
                print(
                    f"  -> TP={m['truePositives']} FP={m['falsePositives']} FN={m['falseNegatives']} "
                    f"P={m['precision']:.2f} R={m['recall']:.2f} F1={m['f1Score']:.2f} "
                    f"({data['executionTimeMs'] / 1000.0:.1f}s)"
                )
            except Exception as error:
                print(f"  -> FAILED: {error}", file=sys.stderr)
                all_results.append({"dataset": name, "pipeline": label, "error": str(error)})

    results_path = BENCHMARK_DIR / "results.json"
    report_path = BENCHMARK_DIR / "REPORT.md"
    results_path.write_text(json.dumps(all_results, indent=2), encoding="utf-8")
    report_path.write_text(format_markdown_report(all_results, args.base_url), encoding="utf-8")

    print(f"\nSaved raw results to {results_path}")
    print(f"Saved Markdown table to {report_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
