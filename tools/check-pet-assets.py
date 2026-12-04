"""Verify both Android editions ship identical, complete, transparent pet animations (no APK)."""
import hashlib
import json
import struct
from pathlib import Path


def inspect_gif(data):
    if data[:6] not in (b"GIF87a", b"GIF89a"):
        raise ValueError("Not GIF")
    width, height, packed = struct.unpack_from("<HHB", data, 6)
    pos = 13 + (3 * (2 ** ((packed & 7) + 1)) if packed & 128 else 0)
    frames = duration = 0
    transparent = False

    def skip_blocks(index):
        while data[index]:
            index += data[index] + 1
        return index + 1

    while pos < len(data):
        kind = data[pos]
        pos += 1
        if kind == 0x3B:
            break
        if kind == 0x21:
            label = data[pos]
            pos += 1
            if label == 0xF9:
                transparent |= bool(data[pos + 1] & 1)
                duration += struct.unpack_from("<H", data, pos + 2)[0]
            pos = skip_blocks(pos)
        elif kind == 0x2C:
            packed = data[pos + 8]
            pos += 9 + (3 * 2 ** ((packed & 7) + 1) if packed & 128 else 0)
            pos = skip_blocks(pos + 1)  # LZW code size then image data
            frames += 1
        else:
            raise ValueError(f"Unexpected GIF block {kind:x}")
    if not (width == 220 and height > 0 and frames > 1 and transparent and duration > 0):
        raise ValueError(f"Invalid/opaque animation: {width}x{height}, {frames} frames, transparent={transparent}")
    return frames


def main():
    workspace = Path(__file__).resolve().parents[2]
    roots = [workspace / name / "app/src/main/assets/dsh_pet" for name in ("QQMiaomiaoAssistant-Basic", "QQMiaomiaoAssistant")]
    catalog = roots[0].joinpath("catalog.json").read_bytes()
    assert catalog == roots[1].joinpath("catalog.json").read_bytes(), "Catalogs differ"
    rows = json.loads(catalog)["animations"]
    names = {row["name"] for row in rows}
    assert len(names) == len(rows) == 115
    assert {"待机呼吸休闲", "睡觉-开始", "睡觉-循环", "睡觉-起来", "被鼠标拖拽悬空反馈"} <= names
    total = frames = 0
    for row in rows:
        left, right = (root.joinpath(row["file"]).read_bytes() for root in roots)
        assert left == right, f"Edition mismatch: {row['name']}"
        assert hashlib.sha256(left).hexdigest() == row["sha256"], f"Corrupt asset: {row['name']}"
        frames += inspect_gif(left)
        total += len(left)
    for filename in ("LICENSE-MIT.txt", "NOTICE.txt"):
        assert roots[0].joinpath(filename).read_bytes() == roots[1].joinpath(filename).read_bytes()
    print(f"PASS: {len(rows)} animations; {frames} frames; {total / 1024 / 1024:.1f} MiB; alpha, hashes and credits match in both editions")


if __name__ == "__main__":
    main()
