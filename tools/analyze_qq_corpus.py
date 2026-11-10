"""Read local QCE HTML/TXT without executing scripts or exporting message bodies.

This is aggregate observation, not a training pipeline or a reply-pair extractor.
No adjacent messages are assumed to be replies. Input files are never changed.
"""
from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass
import json
from pathlib import Path
import re

from analyze_ai_register import metrics

HTML_MESSAGE = re.compile(
    r'"ts":(\d+),"date":"(?:[^"\\]|\\.)*","uid":"(?:[^"\\]|\\.)*",'
    r'"name":"(?:[^"\\]|\\.)*","nameLower":"(?:[^"\\]|\\.)*",'
    r'"text":"((?:[^"\\]|\\.)*)","textTruncated":(true|false)'
)
TXT_HEADER = re.compile(r"(?m)^([^\n]+):\n时间: (\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)\n内容: ?")
MEDIA = re.compile(r"[\[［](?:图片|表情|动画表情|视频|语音|文件|链接|卡片|分享|音乐|小程序|位置)(?:[:：][^\]］]*)?[\]］]")
SYSTEM = re.compile(r"撤回了.{0,60}消息|加入群聊|移出群聊|系统消息|语音通话已结束|戳了戳")
FORWARD = re.compile(r"群聊的聊天记录|查看\d+条转发消息|\[转发")


@dataclass
class Message:
    text: str
    truncated: bool = False


def parse_html(raw: str) -> list[Message]:
    # Selected serialized fields only: QCE's JS wrapper and html field are not valid JSON.
    return [Message(json.loads('"' + m[2] + '"'), m[3] == "true") for m in HTML_MESSAGE.finditer(raw)]


def parse_txt(raw: str) -> list[Message]:
    raw = raw.replace("\r\n", "\n")
    headers = list(TXT_HEADER.finditer(raw))
    result = []
    for i, match in enumerate(headers):
        body = raw[match.end():headers[i + 1].start() if i + 1 < len(headers) else len(raw)].strip()
        # These are exporter fields at the end of the body, not incoming text.
        body = re.split(r"\n(?:资源|提及|回复): ", body, maxsplit=1)[0]
        result.append(Message(body.strip()))
    return result


def clean(text: str) -> str:
    text = text.removeprefix("[回复消息]").strip()
    text = re.sub(r"^(?:[@＠][^@＠\s]+[\s\u2005]+)+", "", text)
    return MEDIA.sub("", text).strip()


def analyze(path: Path) -> tuple[dict, list[str]]:
    raw = path.read_text(encoding="utf-8-sig")
    if path.suffix.lower() == ".html":
        expected = re.search(r'QCE_METADATA:.*?"messageCount":(\d+)', raw)
        records = parse_html(raw)
    else:
        expected = re.search(r"(?m)^消息总数: (\d+)", raw)
        records = parse_txt(raw)
    texts = []
    excluded = Counter()
    for record in records:
        if record.truncated:
            excluded["exporter_truncated"] += 1
        elif SYSTEM.search(record.text):
            excluded["system_or_poke"] += 1
        elif FORWARD.search(record.text):
            excluded["forward_card"] += 1
        elif record.text.lstrip().startswith('/'):
            excluded["slash_command"] += 1
        else:
            text = clean(record.text)
            if not text or not any(c.isalnum() for c in text):
                excluded["media_or_symbols_only"] += 1
            else:
                texts.append(text)
    expected_count = int(expected[1]) if expected else None
    return {"file": path.name, "expected_messages": expected_count, "parsed_messages": len(records),
            "count_matches_header": expected_count == len(records) if expected else None,
            "excluded_from_text_metrics": dict(excluded), "observed_text_metrics": metrics(texts)}, texts


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    results, pooled = [], []
    for path in sorted(args.directory.glob("group_*")):
        if path.suffix.lower() not in {".html", ".txt"}:
            continue
        result, texts = analyze(path)
        results.append(result)
        pooled.extend(texts)
    if not results:
        raise SystemExit("No supported QCE exports found")
    report = {"source": "Local user-provided QCE group exports, aggregate analysis only",
              "limitations": ["Count equality does not prove message identity, completeness, or pairing.",
                              "Text includes possible bot replies, adult RP and copied content; it is not a human-only training corpus.",
                              "No age, gender, identity, group activity or psychological motives are inferred.",
                              "HTML truncated texts and structural placeholders are excluded; text-only thresholds do not measure naturalness."],
              "files": results, "total_parsed": sum(r["parsed_messages"] for r in results),
              "pooled_observed_text_metrics": metrics(pooled)}
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"files": len(results), "parsed_messages": report["total_parsed"],
                      "all_header_counts_match": all(r["count_matches_header"] for r in results),
                      "observed_text_metrics": report["pooled_observed_text_metrics"]}, ensure_ascii=False))
    if any(r["count_matches_header"] is False for r in results):
        raise SystemExit("Parser count differs from exporter header; review report before using statistics")


if __name__ == "__main__":
    main()
