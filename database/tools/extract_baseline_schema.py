#!/usr/bin/env python3
"""Mechanically extract the 16 CREATE TABLE statements from database/jiakao_yidiantong.sql
into database/migrations/V20260101__baseline_schema.sql (SPEC-02B FR-2B-01 / AC-2B-10).

Rules:
- Keeps ONLY the 16 CREATE TABLE statements and their indexes/table options.
- Strips AUTO_INCREMENT = <N> seed offsets so empty environments start at 1.
- Excludes all INSERT INTO, DROP TABLE, ALTER TABLE, SET NAMES, SET FOREIGN_KEY_CHECKS,
  and tool export comments.
"""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
SOURCE_SQL = ROOT / "database" / "jiakao_yidiantong.sql"
TARGET_SQL = ROOT / "database" / "migrations" / "V20260101__baseline_schema.sql"

CREATE_TABLE_PATTERN = re.compile(
    r"(CREATE TABLE `[^`]+`\s*\(.*?\)\s*ENGINE\s*=[^;]+;)",
    re.S,
)
AUTO_INCREMENT_OPT = re.compile(r"\s+AUTO_INCREMENT\s*=\s*\d+")


def extract_baseline(source_text: str) -> tuple[str, list[str]]:
    blocks = CREATE_TABLE_PATTERN.findall(source_text)
    if not blocks:
        raise ValueError("No CREATE TABLE statements found in source SQL.")

    table_names: list[str] = []
    cleaned_blocks: list[str] = []
    for block in blocks:
        match = re.match(r"CREATE TABLE `([^`]+)`", block)
        if not match:
            raise ValueError(f"Malformed CREATE TABLE block: {block[:60]}")
        table_names.append(match.group(1))
        cleaned = AUTO_INCREMENT_OPT.sub("", block).replace("\r\n", "\n").strip()
        cleaned_blocks.append(cleaned)

    header = (
        "-- Schema-only baseline migration generated mechanically by database/tools/extract_baseline_schema.py\n"
        "-- Source: database/jiakao_yidiantong.sql (16 base tables; no data rows, no destructive DDL).\n"
        "-- Do NOT hand-edit; regenerate from source when verifying baseline reproducibility.\n\n"
    )
    return header + "\n\n".join(cleaned_blocks) + "\n", table_names


def main() -> int:
    source_text = SOURCE_SQL.read_text(encoding="utf-8")
    output_sql, tables = extract_baseline(source_text)
    TARGET_SQL.parent.mkdir(parents=True, exist_ok=True)
    TARGET_SQL.write_text(output_sql, encoding="utf-8", newline="\n")
    print(f"Generated {TARGET_SQL.relative_to(ROOT)} with {len(tables)} tables: {', '.join(tables)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
