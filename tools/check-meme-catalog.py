"""梗库目录校验：结构、长度、枚举、去重、体积。

规则与 Kotlin 侧 `MemeCatalog.validate` 保持一致（导入用同一套限制）。
用法（项目根目录 / 任意一侧项目根目录）：
    python tools/check-meme-catalog.py
    python tools/check-meme-catalog.py --both     # 顺带比对另一版逐字节一致
退出码：0 = 通过；1 = 有问题。
"""
import argparse
import json
import os
import re
import sys
from pathlib import Path

PATH = os.path.join("app", "src", "main", "assets", "meme", "catalog.json")
SCOPES = {"GENERAL", "ACG", "GAME", "TECH", "WORK", "LOCAL"}
RISKS = {"SAFE", "EDGY", "SENSITIVE"}
MONTH = re.compile(r"^(?!0000)[0-9]{4}-(0[1-9]|1[0-2])$")
ID = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
VERSION = re.compile(r"^[A-Za-z0-9._-]{1,32}$")
MAX_BYTES, MAX_ENTRIES = 262144, 500
LIMITS = {"title": 24, "meaning": 60, "usage": 80, "avoid": 80, "example": 60, "source": 200}


def text(value):
    return value.strip() if isinstance(value, str) else ""


def length(value):
    # Kotlin String.length counts UTF-16 code units, including surrogate pairs.
    return len(value.encode("utf-16-le", errors="surrogatepass")) // 2


def controls(value):
    return any(ord(ch) < 32 or 127 <= ord(ch) <= 159 for ch in value)


def check(path):
    problems = []
    if not os.path.isfile(path):
        return [f"找不到 {path}"], {}
    size = os.path.getsize(path)
    if size > MAX_BYTES:
        problems.append(f"体积 {size} 字节，超过 {MAX_BYTES}")
    try:
        with open(path, encoding="utf-8") as fh:
            catalog = json.load(fh)
    except Exception as error:  # noqa: BLE001
        return [f"JSON 解析失败：{error}"], {}
    if not isinstance(catalog, dict):
        return ["需要 JSON 目录对象"], {}
    if not VERSION.fullmatch(text(catalog.get("version"))):
        problems.append("version 缺失或非法")
    entries = catalog.get("entries")
    if not isinstance(entries, list):
        return ["缺少 entries 数组"], {}
    if len(entries) > MAX_ENTRIES:
        problems.append(f"{len(entries)} 条，超过上限 {MAX_ENTRIES}")

    seen, scope_count, risk_count, singles = set(), {}, {}, []
    for index, entry in enumerate(entries):
        where = f"#{index}"
        if not isinstance(entry, dict):
            problems.append(f"{where} 不是对象")
            continue
        entry_id = text(entry.get("id"))
        if not ID.fullmatch(entry_id):
            problems.append(f"{where} id 非法：{entry_id!r}")
        elif entry_id in seen:
            problems.append(f"{where} id 重复：{entry_id}")
        else:
            seen.add(entry_id)
        for field, limit in LIMITS.items():
            value = entry.get(field)
            if value is not None and not isinstance(value, str):
                problems.append(f"{where} {field} 必须是文字")
                continue
            content = (value or "").strip()
            if length(content) > limit:
                problems.append(f"{where} {field} {length(content)} 字，超过 {limit}")
            if controls(content):
                problems.append(f"{where} {field} 含控制字符")
            if field in {"title", "meaning", "usage"} and not content:
                problems.append(f"{where} 缺 {field}")
        aliases = entry.get("aliases")
        if not isinstance(aliases, list) or not (1 <= len(aliases) <= 12):
            problems.append(f"{where} aliases 需 1–12 条")
            aliases = []
        for alias in aliases:
            if not isinstance(alias, str) or not alias.strip() or length(alias) > 32 or controls(alias):
                problems.append(f"{where} 别名非法：{alias!r}")
            elif len(alias.strip()) == 1:
                singles.append(entry_id)
        avoid_words = entry.get("avoidWords")
        if avoid_words is not None and (not isinstance(avoid_words, list) or len(avoid_words) > 12 or any(
            not isinstance(word, str) or not 2 <= length(word.strip()) <= 24 or controls(word) for word in avoid_words
        )):
            problems.append(f"{where} avoidWords 需最多 12 个、每个 2–24 字的关键词")
        scope = text(entry.get("scope"))
        if scope not in SCOPES:
            problems.append(f"{where} scope 非法：{scope}")
        risk = text(entry.get("risk"))
        if risk not in RISKS:
            problems.append(f"{where} risk 非法：{risk}")
        months = {}
        for field in ("since", "until"):
            raw_value = entry.get(field)
            value = text(raw_value)
            if raw_value is not None and not isinstance(raw_value, str) or value and not MONTH.fullmatch(value):
                problems.append(f"{where} {field} 格式应为 yyyy-MM：{value}")
            months[field] = value
        if months["since"] and months["until"] and months["since"] > months["until"]:
            problems.append(f"{where} 截止时间早于开始时间")
        scope_count[scope] = scope_count.get(scope, 0) + 1
        risk_count[risk] = risk_count.get(risk, 0) + 1

    stats = {
        "条数": len(entries), "体积": f"{size} 字节",
        "scope": dict(sorted(scope_count.items())),
        "risk": dict(sorted(risk_count.items())),
        "单字梗": singles,
    }
    return problems, stats


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--both", action="store_true", help="顺带比对另一版是否逐字节一致")
    opts = parser.parse_args()

    project = Path(__file__).resolve().parents[1]
    path = project / PATH
    problems, stats = check(path)
    for name, value in stats.get("scope", {}).items():
        print(f"  scope {name}: {value}")
    for name, value in stats.get("risk", {}).items():
        print(f"  risk  {name}: {value}")
    print(f"  条数 {stats.get('条数', 0)}；体积 {stats.get('体积', '?')}；单字梗 {stats.get('单字梗', [])}")

    if opts.both:
        other_name = "QQMiaomiaoAssistant" if project.name == "QQMiaomiaoAssistant-Basic" else "QQMiaomiaoAssistant-Basic"
        other = project.parent / other_name / PATH
        if other.is_file() and path.is_file():
            same = path.read_bytes() == other.read_bytes()
            print(f"  另一版逐字节一致：{same}")
            if not same:
                problems.append("两版 catalog.json 不一致")
        else:
            problems.append("无法完成两版比对：目录文件缺失")

    if problems:
        print("\nFAIL")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print("\nPASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())

