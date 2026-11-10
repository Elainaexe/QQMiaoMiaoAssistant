"""Measure successful local AI replies. No network, training or app corpus output.

Inputs in exported logs are human-authored incoming messages, not human replies.
Metrics are observation aids, not proof of naturalness or provider cache limits.
"""
from __future__ import annotations

import argparse
from collections import defaultdict, deque
import json
import hashlib
import math
from pathlib import Path
import re
import statistics

VOICE = re.compile(r"AI 口吻\[(.*?)\]：(.*?)；(.*?)；接话=")
PREPARE = re.compile(r"准备发送\[(.*?)\]（AI回复）：(.*?) → (.*)$")
SENT = re.compile(r"自动回复已发送\[(.*?)\]: (.*)$")
CACHE = re.compile(r"缓存=命中(\d+)/未命中(\d+)")
MENTION = re.compile(r"^(?:[@＠][^@＠\s]+[\s\u2005]+)+")


def terminal_kind(text: str) -> str:
    tail = text.rstrip().rstrip('”」』"\'').rstrip()
    if not tail:
        return "none"
    last = tail[-1]
    if last in "。．":
        return "period"
    if last == "." and not (tail.endswith("...") or re.search(r"https?://", tail)):
        return "period"
    return {"!": "exclamation", "！": "exclamation", "?": "question", "？": "question",
            "~": "wave", "～": "wave", ";": "semicolon", "；": "semicolon"}.get(last, "none")


def metrics(texts: list[str]) -> dict:
    if not texts:
        return {"samples": 0}
    lengths = sorted(sum(not char.isspace() for char in text) for text in texts)
    def rate(test):
        return round(sum(test(text) for text in texts) / len(texts), 4)
    return {"samples": len(texts), "mean_chars": round(statistics.mean(lengths), 2),
            "p50_chars": statistics.median(lengths), "p90_chars": lengths[math.ceil(len(lengths) * 0.9) - 1],
            "comma_rate": rate(lambda text: bool(re.search(r"[，,]", text))),
            "terminal_mark_rate": rate(lambda text: bool(re.search(r"[。！？!?；;]$", text.rstrip()))),
            "terminal_kind_rates": {kind: rate(lambda text: terminal_kind(text) == kind)
                                    for kind in ("period", "exclamation", "question", "wave", "semicolon", "none")},
            "at_most_8_chars_rate": rate(lambda text: sum(not char.isspace() for char in text) <= 8),
            "at_most_10_chars_rate": rate(lambda text: sum(not char.isspace() for char in text) <= 10),
            "emoji_rate": rate(lambda text: bool(re.search("[\U0001f000-\U0001faff\u2600-\u27bf]", text))),
            "three_clause_signal_rate": rate(lambda text: len(re.findall(r"[，,。；;]", text)) >= 2)}


def analyze(path: Path) -> dict:
    voices = {}
    pending = defaultdict(deque)
    rows = []
    cache_hit = cache_miss = requests = 0
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if match := VOICE.search(line):
            label, persona, group = match.groups()
            contact = label.split(" · ", 1)[-1]
            kind = label.split(" · ", 1)[0]
            voices[contact] = (persona, group, kind)
        if match := PREPARE.search(line):
            contact, incoming, answer = match.groups()
            persona, group, kind = voices.get(contact, ("unknown", "unknown", "unknown"))
            pending[(contact, answer)].append((MENTION.sub("", incoming).strip(), answer, persona, group, kind, contact))
        if match := SENT.search(line):
            key = match.groups()
            if pending[key]:
                rows.append(pending[key].popleft())
        if match := CACHE.search(line):
            requests += 1
            cache_hit += int(match[1])
            cache_miss += int(match[2])
    personas = {}
    for persona in sorted({row[2] for row in rows}):
        selected = [row for row in rows if row[2] == persona]
        personas[persona] = {"group": selected[0][3], "human_incoming": metrics([row[0] for row in selected]),
                             "ai_reply": metrics([row[1] for row in selected])}
    chats = {}
    for kind, contact in sorted({(row[4], row[5]) for row in rows}):
        selected = [row for row in rows if row[4:] == (kind, contact)]
        reference = hashlib.sha256(f"{kind}:{contact}".encode("utf-8")).hexdigest()[:12]
        chats[reference] = {"kind": kind, "human_incoming_preview": metrics([row[0] for row in selected]),
                            "ai_reply": metrics([row[1] for row in selected]),
                            "personas": sorted({row[2] for row in selected})}
    daily = metrics([row[1] for row in rows if row[3] == "日常聊天"])
    references = {"p50_chars": 15, "p90_chars": 30, "comma_rate": 0.30,
                  "terminal_mark_rate": 0.10, "emoji_rate": 0.05}
    return {"log": path.name, "successful_pairs": len(rows), "per_persona": personas, "per_chat": chats,
            "daily_ai": daily, "exploratory_reference_limits": references,
            "above_reference": [key for key, value in references.items() if daily.get(key, 0) > value],
            "small_daily_sample": daily["samples"] < 20,
            "cache": {"requests_with_reported_usage": requests, "hit_tokens": cache_hit, "miss_tokens": cache_miss,
                      "weighted_hit_rate": round(cache_hit / (cache_hit + cache_miss), 4) if cache_hit + cache_miss else None}}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    report = {"provenance": "Human incoming vs AI replies; no human-reply corpus available",
              "limitation": "Incoming text is a potentially truncated log preview. Chat references are hashed; no chat names or message bodies are exported. Small samples and punctuation cannot measure naturalness. This tool reads runtime logs, not the separate human group corpus.",
              "logs": [analyze(path) for path in args.logs]}
    text = json.dumps(report, ensure_ascii=False, indent=2)
    if args.report:
        args.report.write_text(text + "\n", encoding="utf-8")
    print(text)


if __name__ == "__main__":
    main()
