"""Validate local meme catalogs and require identical assets in both Android projects."""
import json
import re
from pathlib import Path


def validate(path):
    raw = path.read_bytes()
    assert len(raw) <= 65536, "catalog exceeds 64 KiB"
    root = json.loads(raw)
    assert re.fullmatch(r"[A-Za-z0-9._-]{1,32}", root.get("version", ""))
    rows = root["entries"]
    assert isinstance(rows, list) and len(rows) <= 200
    seen = set()
    for row in rows:
        assert re.fullmatch(r"[A-Za-z0-9_-]{1,64}", row["id"]) and row["id"] not in seen
        seen.add(row["id"])
        for key, maximum in dict(title=24, meaning=60, usage=80, avoid=80, example=60, source=200).items():
            value = row.get(key, "")
            assert isinstance(value, str) and len(value) <= maximum and not any(ord(c) < 32 or 127 <= ord(c) < 160 for c in value)
            if key in ("title", "meaning", "usage"):
                assert value.strip()
        aliases = row["aliases"]
        assert isinstance(aliases, list) and 1 <= len(aliases) <= 12
        assert all(isinstance(a, str) and a.strip() and len(a) <= 32 and not any(ord(c) < 32 for c in a) for a in aliases)
        assert row["risk"] in ("SAFE", "EDGY", "SENSITIVE")
        assert row["scope"] in ("GENERAL", "ACG", "GAME", "TECH", "WORK", "LOCAL")
        for key in ("since", "until"):
            value = row.get(key, "")
            assert not value or re.fullmatch(r"[0-9]{4}-(0[1-9]|1[0-2])", value) and int(value[:4]) > 0
        assert not row.get("since") or not row.get("until") or row["since"] <= row["until"]
    return raw, len(rows)


if __name__ == "__main__":
    workspace = Path(__file__).resolve().parents[2]
    left, count = validate(workspace / "QQMiaomiaoAssistant-Basic/app/src/main/assets/meme/catalog.json")
    right, _ = validate(workspace / "QQMiaomiaoAssistant/app/src/main/assets/meme/catalog.json")
    assert left == right, "catalogs differ"
    print(f"PASS: {count} meme entries, {len(left)} bytes; both catalogs identical")
