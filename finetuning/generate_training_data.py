"""Generate ChatML JSONL training & validation data for QLoRA fine-tuning of Qwen3-4B.

Creates synthetic, multi-domain datasets that are 100% disjoint from benchmarks/
(zero data leakage), runs the real Python baseline tools on each dataset, and
produces verified gold JSON reports matching REPORT_JSON_SCHEMA.

Usage (from repo root):
    ai-agent\\.venv\\Scripts\\python.exe finetuning\\generate_training_data.py
"""

from __future__ import annotations

import json
import random
import sys
from pathlib import Path
from typing import Any

import pandas as pd

REPO_ROOT = Path(__file__).resolve().parent.parent
AI_AGENT_DIR = REPO_ROOT / "ai-agent"
FINETUNE_DIR = Path(__file__).resolve().parent

# Allow importing the real RAISE AI Agent modules directly
sys.path.insert(0, str(AI_AGENT_DIR))

from config import settings  # noqa: E402
from services.assessment import ASSESS_SYSTEM_PROMPT, baseline_plan, verify_findings  # noqa: E402
from services.llm_client import to_limited_json  # noqa: E402
from services.tools import execute_analysis_tool  # noqa: E402


# 6 domains completely disjoint from benchmarks/ (iris, clinical, hr, sensors)
DOMAINS: list[dict[str, Any]] = [
    {
        "name": "ecommerce_orders",
        "id_col": "order_id",
        "id_prefix": "ORD",
        "num_col": "price_eur",
        "num_range": (15.0, 120.0),
        "outlier_val": "2450.0",
        "cat_col": "category",
        "categories": ["Electronics", "Books", "Apparel", "Home"],
        "start_col": "order_date",
        "end_col": "delivery_date",
        "pii_col": "customer_email",
        "pii_type": "email",
        "pii_values": [
            "alex.k@shopmail.org", "lena.m@shopmail.org", "nikos.p@shopmail.org",
            "maria.t@shopmail.org", "giorgos.d@shopmail.org",
        ],
    },
    {
        "name": "energy_meters",
        "id_col": "meter_id",
        "id_prefix": "MTR",
        "num_col": "kwh_reading",
        "num_range": (100.0, 450.0),
        "outlier_val": "9800.0",
        "cat_col": "tariff_plan",
        "categories": ["Residential", "Commercial", "Green", "Night"],
        "start_col": "period_start",
        "end_col": "period_end",
        "pii_col": "account_iban",
        "pii_type": "iban",
        "pii_values": [
            "GR1601101250000000012300695", "GR9608100010000001234567890",
            "DE89370400440532013000", "FR7630006000011234567890189",
        ],
    },
    {
        "name": "agriculture_plots",
        "id_col": "plot_id",
        "id_prefix": "PLT",
        "num_col": "soil_ph",
        "num_range": (5.5, 7.8),
        "outlier_val": "88.5",
        "cat_col": "crop_type",
        "categories": ["Wheat", "Olive", "Barley", "Corn"],
        "start_col": "planting_date",
        "end_col": "harvest_date",
        "pii_col": "owner_phone",
        "pii_type": "phone",
        "pii_values": [
            "+30 6941234567", "+30 6977654321", "+30 6931122334", "+30 6989988776",
        ],
    },
    {
        "name": "university_courses",
        "id_col": "record_id",
        "id_prefix": "REC",
        "num_col": "exam_score",
        "num_range": (50.0, 98.0),
        "outlier_val": "995.0",
        "cat_col": "faculty",
        "categories": ["Informatics", "Physics", "Economics", "Law"],
        "start_col": "enrollment_date",
        "end_col": "exam_date",
        "pii_col": "student_email",
        "pii_type": "email",
        "pii_values": [
            "s.ioannou@uni.example.edu", "k.petrou@uni.example.edu",
            "e.makri@uni.example.edu", "d.nikolaou@uni.example.edu",
        ],
    },
    {
        "name": "logistics_shipments",
        "id_col": "shipment_id",
        "id_prefix": "SHP",
        "num_col": "weight_kg",
        "num_range": (2.0, 35.0),
        "outlier_val": "740.0",
        "cat_col": "carrier",
        "categories": ["FastTrack", "EuroCargo", "SeaLine", "AirPost"],
        "start_col": "ship_date",
        "end_col": "arrival_date",
        "pii_col": "recipient_email",
        "pii_type": "email",
        "pii_values": [
            "info.buyer1@cargo.example.com", "info.buyer2@cargo.example.com",
            "info.buyer3@cargo.example.com", "info.buyer4@cargo.example.com",
        ],
    },
    {
        "name": "air_quality_stations",
        "id_col": "reading_id",
        "id_prefix": "AIR",
        "num_col": "pm25_ug",
        "num_range": (6.0, 28.0),
        "outlier_val": "620.0",
        "cat_col": "city_zone",
        "categories": ["Center", "Harbor", "Suburb", "Industrial"],
        "start_col": "window_start",
        "end_col": "window_end",
        "pii_col": "operator_email",
        "pii_type": "email",
        "pii_values": [
            "op1@airnet.example.org", "op2@airnet.example.org", "op3@airnet.example.org",
        ],
    },
]


def _make_base_dataframe(
    rng: random.Random,
    domain: dict[str, Any],
    n_rows: int,
    include_pii_col: bool,
) -> pd.DataFrame:
    rows = []
    low, high = domain["num_range"]
    for i in range(1, n_rows + 1):
        month = ((i - 1) % 9) + 1
        day = ((i - 1) % 20) + 1
        row = {
            domain["id_col"]: f"{domain['id_prefix']}{i:03d}",
            domain["num_col"]: f"{rng.uniform(low, high):.1f}",
            domain["cat_col"]: domain["categories"][(i - 1) % len(domain["categories"])],
            domain["start_col"]: f"2024-{month:02d}-{day:02d}",
            domain["end_col"]: f"2024-{month:02d}-{day + 4:02d}",
        }
        if include_pii_col:
            row[domain["pii_col"]] = domain["pii_values"][(i - 1) % len(domain["pii_values"])]
        rows.append(row)

    df = pd.DataFrame(rows)
    df.index = pd.RangeIndex(start=1, stop=len(df) + 1)
    return df


def _build_madmp(domain: dict[str, Any], include_pii_col: bool, declare_no_personal: bool) -> dict[str, Any]:
    props: dict[str, Any] = {
        domain["id_col"]: {"type": "string", "unique": True},
        domain["num_col"]: {"type": "number"},
        domain["cat_col"]: {"type": "string", "enum": domain["categories"]},
        domain["start_col"]: {"type": "string"},
        domain["end_col"]: {"type": "string"},
    }
    if include_pii_col:
        props[domain["pii_col"]] = {"type": "string"}
    return {
        "dmp": {
            "title": f"{domain['name']} Research Dataset",
            "description": f"Curated dataset for {domain['name']} analysis.",
            "dataset": [
                {
                    "title": domain["name"],
                    "personal_data": "no" if declare_no_personal else "yes",
                    "payload_schema": {
                        "type": "object",
                        "properties": props,
                        "required": [domain["id_col"], domain["num_col"]],
                    },
                }
            ],
        }
    }


def _generate_one_example(rng: random.Random, idx: int) -> dict[str, Any]:
    domain = DOMAINS[idx % len(DOMAINS)]
    n_rows = rng.randint(14, 22)
    is_clean = (idx % 5 == 0)  # 20% clean negative-control examples

    possible_defects = [
        "completeness",
        "validity",
        "uniqueness",
        "consistency_typo",
        "consistency_date",
        "plausibility",
        "privacy",
    ]
    chosen_defects = [] if is_clean else rng.sample(possible_defects, k=rng.randint(1, 3))
    include_pii = "privacy" in chosen_defects
    use_madmp = include_pii or rng.random() < 0.45

    df = _make_base_dataframe(rng, domain, n_rows, include_pii_col=include_pii)
    schema = _build_madmp(domain, include_pii_col=include_pii, declare_no_personal=include_pii) if use_madmp else None
    gold_findings: list[dict[str, Any]] = []

    # Inject controlled defects on distinct row indices so every gold finding is 100% verifiable
    available_rows = list(range(2, n_rows - 1))
    rng.shuffle(available_rows)

    for defect in chosen_defects:
        if not available_rows:
            break
        r = available_rows.pop()

        if defect == "completeness":
            df.at[r, domain["num_col"]] = ""
            gold_findings.append({
                "dimension": "completeness",
                "column": domain["num_col"],
                "issue": f"Missing value in {domain['num_col']}",
                "severity": "medium",
                "rows": [r],
                "evidence": [""],
                "explanation": f"Row {r} has an empty value in '{domain['num_col']}'.",
                "recommendation": f"Review row {r} and populate or document the missing '{domain['num_col']}' value.",
                "source_tool": "assess_data_quality",
            })

        elif defect == "validity":
            bad_val = rng.choice(["invalid", "not_a_number", "err_val"])
            df.at[r, domain["num_col"]] = bad_val
            gold_findings.append({
                "dimension": "validity",
                "column": domain["num_col"],
                "issue": f"Non-numeric value in {domain['num_col']}",
                "severity": "high",
                "rows": [r],
                "evidence": [bad_val],
                "explanation": f"Row {r} contains non-numeric text '{bad_val}' in numeric column '{domain['num_col']}'.",
                "recommendation": f"Correct or remove the invalid text value '{bad_val}' at row {r}.",
                "source_tool": "assess_data_quality",
            })

        elif defect == "uniqueness" and r + 1 <= n_rows:
            # Make row r+1 an exact duplicate of row r
            for col in df.columns:
                df.at[r + 1, col] = df.at[r, col]
            dup_id = str(df.at[r, domain["id_col"]])
            gold_findings.append({
                "dimension": "uniqueness",
                "column": domain["id_col"],
                "issue": f"Duplicate identifier in {domain['id_col']}",
                "severity": "high",
                "rows": [r, r + 1],
                "evidence": [dup_id],
                "explanation": f"Rows {r} and {r + 1} are duplicate records sharing {domain['id_col']}='{dup_id}'.",
                "recommendation": f"Remove the redundant duplicate record at row {r + 1}.",
                "source_tool": "detect_duplicates",
            })

        elif defect == "consistency_typo":
            orig = str(df.at[r, domain["cat_col"]])
            typo = orig[0].lower() + orig[1].upper() + orig[2:]
            df.at[r, domain["cat_col"]] = typo
            gold_findings.append({
                "dimension": "consistency",
                "column": domain["cat_col"],
                "issue": f"Inconsistent casing in {domain['cat_col']}",
                "severity": "medium",
                "rows": [r],
                "evidence": [typo],
                "explanation": f"Row {r} uses inconsistent casing '{typo}' instead of standard '{orig}'.",
                "recommendation": f"Standardize '{typo}' to '{orig}' in column '{domain['cat_col']}'.",
                "source_tool": "assess_data_quality",
            })

        elif defect == "consistency_date":
            df.at[r, domain["start_col"]] = "15/06/2024"
            df.at[r, domain["end_col"]] = "2024-05-01"
            gold_findings.append({
                "dimension": "consistency",
                "column": domain["start_col"],
                "issue": f"Mixed date format and inverted range in {domain['start_col']}",
                "severity": "medium",
                "rows": [r],
                "evidence": ["15/06/2024"],
                "explanation": f"Row {r} uses DD/MM/YYYY ('15/06/2024') instead of ISO YYYY-MM-DD and starts after '{domain['end_col']}'.",
                "recommendation": "Standardize all dates to ISO-8601 (YYYY-MM-DD) and verify start/end chronological order.",
                "source_tool": "check_temporal_consistency",
            })

        elif defect == "plausibility":
            out_val = domain["outlier_val"]
            df.at[r, domain["num_col"]] = out_val
            gold_findings.append({
                "dimension": "plausibility",
                "column": domain["num_col"],
                "issue": f"Extreme implausible outlier in {domain['num_col']}",
                "severity": "high",
                "rows": [r],
                "evidence": [out_val],
                "explanation": f"Row {r} has value {out_val} in '{domain['num_col']}', far outside the normal range {domain['num_range']}.",
                "recommendation": f"Verify whether {out_val} at row {r} is a data entry or unit conversion error.",
                "source_tool": "detect_numeric_outliers",
            })

        elif defect == "privacy":
            pii_col = domain["pii_col"]
            sample_vals = [str(df.at[1, pii_col]), str(df.at[2, pii_col])]
            gold_findings.append({
                "dimension": "privacy",
                "column": pii_col,
                "issue": f"Personal data ({domain['pii_type']}) detected contradicting maDMP",
                "severity": "high",
                "rows": [1, 2, 3],
                "evidence": sample_vals,
                "explanation": (
                    f"Column '{pii_col}' contains {domain['pii_type']} PII while the uploaded maDMP "
                    "declares personal_data='no'."
                ),
                "recommendation": f"Anonymize or remove '{pii_col}' before sharing, or update maDMP personal_data to 'yes'.",
                "source_tool": "detect_pii",
            })

    # Run the EXACT production baseline tools to build the realistic user prompt
    baseline: dict[str, Any] = {}
    for tool_name, tool_args in baseline_plan(has_schema=schema is not None):
        baseline[tool_name] = execute_analysis_tool(
            name=tool_name,
            arguments=tool_args,
            df=df,
            session_schema=schema,
            session_metadata=None,
        )

    per_tool_chars = max(1800, settings.max_tool_result_chars // max(1, len(baseline)))
    baseline_text = "\n\n".join(
        f"### {name}\n{to_limited_json(res, per_tool_chars)}" for name, res in baseline.items()
    )

    # Verify gold findings against the real DataFrame to guarantee 100% clean labels
    verified_gold, rejected_gold = verify_findings(gold_findings, df)
    assert not rejected_gold, f"Unexpected rejected gold finding: {rejected_gold}"

    # Strip internal verifier fields ('id', 'origin', 'verification') from the assistant target JSON
    clean_target_findings = [
        {
            "dimension": f["dimension"],
            "column": f["column"],
            "issue": f["issue"],
            "severity": f["severity"],
            "rows": f["rows"],
            "evidence": f["evidence"],
            "explanation": f["explanation"],
            "recommendation": f["recommendation"],
            "source_tool": f["source_tool"],
        }
        for f in verified_gold
    ]

    summary = (
        f"No data quality issues were detected in {domain['name']}. The dataset is clean and consistent."
        if not clean_target_findings
        else f"Detected {len(clean_target_findings)} verified data quality issue(s) in {domain['name']}."
    )

    target_report = json.dumps({"summary": summary, "findings": clean_target_findings}, ensure_ascii=False)

    user_prompt = (
        f"Baseline tool results for dataset '{domain['name']}.csv':\n\n"
        f"{baseline_text}\n\n"
        "Now write the final report as JSON with keys 'summary' and 'findings'. "
        "Each finding: dimension (completeness|validity|uniqueness|consistency|plausibility|privacy), "
        "column (exact column name or null for dataset-level problems), issue (short title), "
        "severity (low|medium|high), rows (1-based row numbers taken from tool results), "
        "evidence (the actual cell values), explanation, recommendation, source_tool. "
        "Output only JSON."
    )

    return {
        "messages": [
            {"role": "system", "content": ASSESS_SYSTEM_PROMPT.strip()},
            {"role": "user", "content": user_prompt},
            {"role": "assistant", "content": target_report},
        ]
    }


def main() -> None:
    rng = random.Random(42)
    total = 200
    examples = [_generate_one_example(rng, i) for i in range(total)]
    rng.shuffle(examples)

    train_split = examples[:170]
    val_split = examples[170:]

    train_path = FINETUNE_DIR / "train.jsonl"
    val_path = FINETUNE_DIR / "val.jsonl"

    train_path.write_text(
        "\n".join(json.dumps(ex, ensure_ascii=False) for ex in train_split) + "\n",
        encoding="utf-8",
    )
    val_path.write_text(
        "\n".join(json.dumps(ex, ensure_ascii=False) for ex in val_split) + "\n",
        encoding="utf-8",
    )
    print(f"Generated {len(train_split)} train examples -> {train_path}")
    print(f"Generated {len(val_split)} val examples   -> {val_path}")


if __name__ == "__main__":
    main()
