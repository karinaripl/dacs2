#!/usr/bin/env python3
"""Add deterministic, unique scale objects without changing the hand-authored fixtures."""
import argparse
import csv
import hashlib
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DATA = ROOT / "data"
MANIFEST = ROOT / "manifest.json"
CSV_MANIFEST = ROOT / "manifest.csv"
SUMMARY = ROOT / "summary.json"


def body_for(index: int) -> bytes:
    partition = (index - 1) // 100
    return (
        "DACS synthetic scale fixture v1\n"
        f"Object: scale-{index:06d}\n"
        f"Partition: {partition:03d}\n"
        "Purpose: collection-size and pagination checks.\n"
        "This generated record contains no personal or business data.\n"
    ).encode("utf-8")


def write_json(path: Path, value: object) -> None:
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--total", type=int, default=10_000,
                        help="Combined target count including existing hand-authored fixtures (default: 10000).")
    args = parser.parse_args()
    if args.total < 1:
        parser.error("--total must be positive")

    rows = json.loads(MANIFEST.read_text(encoding="utf-8"))
    base_rows = [row for row in rows if row.get("scenario") != "SCALE"]
    scale_rows = [row for row in rows if row.get("scenario") == "SCALE"]
    needed = args.total - len(base_rows)
    if needed < 0 or len(scale_rows) > needed:
        raise SystemExit("Refusing to remove existing objects; choose a total at least as large as the current kit.")

    scale_root = DATA / "Scale"
    registered = {row["path"]: row for row in scale_rows}
    expected_paths: set[str] = set()
    added_bytes = 0
    for index in range(1, needed + 1):
        relative = f"Scale/part-{(index - 1) // 100:03d}/object-{index:06d}.txt"
        expected_paths.add(relative)
        content = body_for(index)
        digest = hashlib.sha256(content).hexdigest()
        path = DATA / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            existing = path.read_bytes()
            if existing != content:
                raise SystemExit(f"Refusing to overwrite a different scale object: {relative}")
        else:
            path.write_bytes(content)
        added_bytes += len(content)
        if relative not in registered:
            age = index % 7 + 1
            registered[relative] = {
                "path": relative,
                "scenario": "SCALE",
                "modified_days_ago": age,
                "created_days_ago": age + 30,
                "last_read_days_ago": age,
                "bytes": len(content),
                "sha256": digest,
                "duplicate_group": "",
                "expected_s3_full": "KEEP",
                "expected_filesystem": "No aging finding expected",
                "policy_setup": "",
                "notes": "Generated unique scale object with synthetic recent audit read; not a recommendation scenario.",
            }

    actual_scale_paths = {
        path.relative_to(DATA).as_posix()
        for path in scale_root.rglob("*") if path.is_file()
    } if scale_root.exists() else set()
    if actual_scale_paths != expected_paths:
        raise SystemExit("Scale directory contains unregistered or missing files; no manifests were rewritten.")

    rows = base_rows + [registered[path] for path in sorted(expected_paths)]
    write_json(MANIFEST, rows)
    fields = list(rows[0])
    with CSV_MANIFEST.open("w", encoding="utf-8-sig", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)

    summary = json.loads(SUMMARY.read_text(encoding="utf-8"))
    summary["objects"] = len(rows)
    summary["bytes"] = sum(row["bytes"] for row in rows)
    summary["scenario_groups"] = dict(sorted(Counter(row["scenario"] for row in rows).items()))
    write_json(SUMMARY, summary)
    print(json.dumps({
        "total_objects": len(rows),
        "hand_authored_objects": len(base_rows),
        "generated_scale_objects": needed,
        "generated_scale_bytes": added_bytes,
        "total_manifest_bytes": summary["bytes"],
    }, indent=2))


if __name__ == "__main__":
    main()
