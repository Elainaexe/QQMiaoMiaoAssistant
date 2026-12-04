"""Verify both editions ship complete original-resolution RGB/alpha videos (no APK)."""
import concurrent.futures
import hashlib
import json
import subprocess
from pathlib import Path


def main():
    workspace = Path(__file__).resolve().parents[2]
    roots = [workspace / name / "app/src/main/assets/dsh_pet" for name in ("QQMiaomiaoAssistant-Basic", "QQMiaomiaoAssistant")]
    catalog = roots[0].joinpath("catalog.json").read_bytes()
    assert catalog == roots[1].joinpath("catalog.json").read_bytes(), "Catalogs differ"
    data = json.loads(catalog)
    assert data["format"] == "rgb-alpha-h264-v1"
    assert (data["width"], data["height"], data["fps"]) == (640, 360, 24)
    rows = data["animations"]
    names = {row["name"] for row in rows}
    assert len(names) == len(rows) == 115
    assert {"待机呼吸休闲", "睡觉-开始", "睡觉-循环", "睡觉-起来", "被鼠标拖拽悬空反馈"} <= names
    expected = {row["file"] for row in rows}
    for root in roots:
        assert {path.name for path in root.glob("*.mp4")} == expected
        assert not list(root.glob("*.gif")), "Old low-resolution GIFs still bundled"

    def verify(row):
        left, right = (root.joinpath(row["file"]).read_bytes() for root in roots)
        assert left == right, f"Edition mismatch: {row['name']}"
        assert hashlib.sha256(left).hexdigest() == row["sha256"], f"Corrupt asset: {row['name']}"
        result = subprocess.run(["ffprobe", "-v", "error", "-threads", "1", "-count_frames",
            "-show_entries", "stream=codec_name,width,height,r_frame_rate,nb_read_frames,profile",
            "-of", "json", str(roots[0] / row["file"])], capture_output=True, check=True, timeout=30)
        streams = json.loads(result.stdout)["streams"]
        assert len(streams) == 1, "Pet videos must contain no audio"
        stream = streams[0]
        assert stream["codec_name"] == "h264" and "Baseline" in stream["profile"]
        assert (stream["width"], stream["height"], stream["r_frame_rate"]) == (1280, 360, "24/1"), row["name"]
        frames = int(stream["nb_read_frames"])
        assert frames > 1, row["name"]
        return frames, len(left)

    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        results = list(pool.map(verify, rows))
    for filename in ("LICENSE-MIT.txt", "NOTICE.txt"):
        assert roots[0].joinpath(filename).read_bytes() == roots[1].joinpath(filename).read_bytes()
    print(f"PASS: {len(rows)} animations; {sum(x[0] for x in results)} decoded frames; "
          f"{sum(x[1] for x in results) / 1024 / 1024:.1f} MiB; 640x360 + alpha at 24fps, no audio, both editions match")


if __name__ == "__main__":
    main()
