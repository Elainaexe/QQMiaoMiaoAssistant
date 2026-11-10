"""Inspect local QQ ZIP backups without changing/extracting originals or using a key.

Only standard-library metadata and database-read probes are written to the report.
This is a format probe, not a decryptor; failure does not prove where a key lives.
"""
from __future__ import annotations

import argparse
from collections import Counter
import json
import math
from pathlib import Path
import re
import sqlite3
import zipfile


def sqlite_probe(data: bytes, repair_header: bool) -> dict:
    db = sqlite3.connect(":memory:")
    try:
        candidate = b"SQLite format 3\x00" + data[16:] if repair_header else data
        db.deserialize(candidate)
        count = db.execute("SELECT count(*) FROM sqlite_schema").fetchone()[0]
        return {"readable": True, "schema_entries": count}
    except sqlite3.Error as error:
        return {"readable": False, "error": str(error)}
    finally:
        db.close()


def inspect(path: Path) -> dict:
    result = {"file": path.name, "size": path.stat().st_size, "zip": zipfile.is_zipfile(path), "entries": []}
    if not result["zip"]:
        return result
    with zipfile.ZipFile(path) as archive:
        for item in archive.infolist():
            if item.is_dir():
                continue
            entry = {"entry": item.filename, "size": item.file_size, "compression": item.compress_type,
                     "zip_encrypted": bool(item.flag_bits & 1)}
            result["entries"].append(entry)
            if item.flag_bits & 1:
                continue
            with archive.open(item) as stream:
                sample = stream.read(65536)
            counts = Counter(sample)
            entry.update(header_hex=sample[:32].hex(),
                         entropy_64k=round(-sum(n / len(sample) * math.log2(n / len(sample))
                                                 for n in counts.values()), 4) if sample else 0,
                         utf8_chinese_runs_4plus=len(re.findall(r"[\u4e00-\u9fff]{4,}", sample.decode("utf-8", "replace"))),
                         schema_markers=sum(sample.count(marker) for marker in (b"CREATE TABLE", b"sqlite_master", b"sqlite_schema")))
            if item.filename.startswith("db/") and item.file_size <= 128 * 1024 * 1024:
                data = archive.read(item)  # No filesystem extraction, including potentially unsafe ZIP paths.
                entry["sqlite_original"] = sqlite_probe(data, False)
                entry["sqlite_header_repaired_in_memory"] = sqlite_probe(data, True)
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    report = {"method": "Local ZIP inspection; SQLite read probes; original files unchanged",
              "limitation": "No readable records is not proof of a specific encryption algorithm or missing key",
              "backups": [inspect(path) for path in sorted(args.directory.glob("*.bak"))]}
    text = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        args.report.write_text(text + "\n", encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
