"""Convert upstream VP9-alpha animations to transparent GIFs supported since Android 7.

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
        filename = digest[:20] + ".gif"
        target = output / filename
        if args.overwrite or not target.is_file():
            subprocess.run([
                args.ffmpeg, "-nostdin", "-y", "-hide_banner", "-loglevel", "error",
                "-threads", "1", "-c:v", "libvpx-vp9", "-i", str(source),
                "-filter_complex_threads", "1", "-filter_complex",
                "fps=10,scale=220:-1:flags=lanczos,split[a][b];"
                "[a]palettegen=max_colors=96:reserve_transparent=1[p];"
                "[b][p]paletteuse=dither=bayer:bayer_scale=3:alpha_threshold=128",
                "-loop", "0", str(target)
            ], check=True)
        return {"name": source.stem, "file": filename, "sourceSha256": digest,
                "sha256": hashlib.sha256(target.read_bytes()).hexdigest()}

    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        animations = list(pool.map(convert, sources))
    (output / "catalog.json").write_text(json.dumps({
        "source": "https://github.com/PC2005-cloud/dsh-pet", "version": "0.4.11",
        "changes": "VP9 alpha → GIF, 220px wide, 10fps, 96 colors; original animation content unchanged",
        "animations": animations
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(args.source / "LICENSE", output / "LICENSE-MIT.txt")
    print(f"Imported {len(animations)} transparent animations to {output}")


if __name__ == "__main__":
    main()
