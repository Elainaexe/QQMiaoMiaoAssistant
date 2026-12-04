"""Convert VP9-alpha to Android-compatible H.264 with RGB and alpha packed side by side.

Usage: python tools/import-dsh-pet.py /path/to/dsh-pet-source --ffmpeg /path/to/ffmpeg
Only media is imported. Electron, Node services, API keys and desktop tools are not bundled.
"""
import argparse
import concurrent.futures
import hashlib
import json
import shutil
import subprocess
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--overwrite", action="store_true")
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    output = root / "app/src/main/assets/dsh_pet"
    output.mkdir(parents=True, exist_ok=True)
    sources = sorted((args.source / "dsh-pet/assets/webm").glob("*.webm"))
    if not sources:
        raise SystemExit("No upstream WebM assets found")

    def convert(source):
        digest = hashlib.sha256(source.read_bytes()).hexdigest()
        filename = digest[:20] + ".mp4"
        target = output / filename
        if args.overwrite or not target.is_file():
            temporary = target.with_suffix(".tmp.mp4")
            try:
                subprocess.run([
                    args.ffmpeg, "-nostdin", "-y", "-hide_banner", "-loglevel", "error",
                    "-threads", "1", "-c:v", "libvpx-vp9", "-i", str(source),
                    "-filter_complex_threads", "1", "-filter_complex",
                    "[0:v]split[c][a];[c]format=yuv420p[rgb];"
                    "[a]alphaextract,format=yuv420p[alpha];[rgb][alpha]hstack=inputs=2[v]",
                    "-map", "[v]", "-an", "-c:v", "libx264", "-threads", "2",
                    "-preset", "medium", "-crf", "18", "-profile:v", "baseline",
                    "-level", "3.1", "-pix_fmt", "yuv420p", "-g", "48",
                    "-movflags", "+faststart", str(temporary)
                ], check=True, timeout=120)
                temporary.replace(target)
            finally:
                temporary.unlink(missing_ok=True)
        return {"name": source.stem, "file": filename, "sourceSha256": digest,
                "sha256": hashlib.sha256(target.read_bytes()).hexdigest()}

    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        animations = list(pool.map(convert, sources))
    (output / "catalog.json").write_text(json.dumps({
        "source": "https://github.com/PC2005-cloud/dsh-pet", "version": "0.4.11",
        "format": "rgb-alpha-h264-v1", "width": 640, "height": 360, "fps": 24,
        "changes": "VP9 alpha → H.264 baseline CRF18; original 640x360/24fps, RGB left / grayscale alpha right in a 1280x360 frame; original content unchanged",
        "animations": animations
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(args.source / "LICENSE", output / "LICENSE-MIT.txt")
    print(f"Imported {len(animations)} transparent animations to {output}")


if __name__ == "__main__":
    main()
