"""Convert VP9-alpha to Android-compatible H.264 with RGB and alpha packed side by side.

Usage: python tools/import-dsh-pet.py /path/to/dsh-pet-source --ffmpeg /path/to/ffmpeg
Only media is imported. Electron, Node services, API keys and desktop tools are not bundled.
"""
import argparse
import concurrent.futures
import hashlib
import json
import shutil
from pathlib import Path
from pet_alpha_bleed import convert_video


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
                convert_video(source, temporary, args.ffmpeg)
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
        # Do not claim an encoding change for cached files made by an older converter.
        "changes": "VP9 alpha → H.264 baseline CRF18; original 640x360/24fps, RGB left / grayscale alpha right in a 1280x360 frame; original content unchanged. Newly converted clips use transparent-edge RGB bleeding and animation tuning; use --overwrite to refresh cached clips.",
        "animations": animations
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(args.source / "LICENSE", output / "LICENSE-MIT.txt")
    print(f"Imported {len(animations)} transparent animations to {output}")


if __name__ == "__main__":
    main()
