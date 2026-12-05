"""宠物动画画质检查：透明边是否被 4:2:0 色度拖黑 / RGB 是否被预乘。

用法（在项目根目录）：
    python tools/check_pet_alpha.py            # 抽样 6 段
    python tools/check_pet_alpha.py --all      # 全部 115 段
    python tools/check_pet_alpha.py --count 3  # 指定抽样数量

判定：
  * bg_rgb 接近 0  → 透明区没有做颜色扩张，浅色主题下会有暗边（应做 alpha bleeding）
  * ratio_b < 0.9  → 蓝色通道被黑背景拖低，说明色度渗色明显
  * rgb_is_premultiplied=True → 与着色器 rgb*alpha 冲突，会二次变暗

退出码：0 = 通过，1 = 建议重导素材。需要 ffmpeg 与 Pillow（工作区自带 Python 即可）。
"""
import argparse
import os
import random
import shutil
import subprocess
import sys

import numpy as np

ASSETS = os.path.join("app", "src", "main", "assets", "dsh_pet")
FFMPEG = shutil.which("ffmpeg") or r"D:\githubproject\ffmpeg-9.0.1-full_build\ffmpeg-9.0.1-full_build\bin\ffmpeg.exe"


def read_frame(path, width, height):
    """直接读一帧原始 RGBA，不落临时文件（沙盒里子进程写临时目录可能被拒）。"""
    raw = subprocess.run([FFMPEG, "-v", "error", "-i", path, "-frames:v", "1",
                          "-f", "rawvideo", "-pix_fmt", "rgba", "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.uint8)[:width * height * 4].reshape(height, width, 4).astype(np.float32)


def dilate(mask, radius=3):
    out = mask.copy()
    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            out |= np.roll(np.roll(mask, dy, axis=0), dx, axis=1)
    return out


def measure(frame):
    height, width, _ = frame.shape
    half = width // 2
    rgb, alpha = frame[:, :half, :3], frame[:, half:, 0]
    transparent = alpha < 8
    opaque = alpha > 250
    bg = rgb[transparent].mean(axis=0) if transparent.any() else np.zeros(3)
    body = rgb[opaque].mean(axis=0) if opaque.any() else np.zeros(3)
    semi = (alpha > 100) & (alpha < 160) & dilate(opaque, 3)
    if semi.sum() >= 50 and body.max() > 1:
        ratio = rgb[semi].mean(axis=0) / np.maximum(body, 1e-6)
    else:
        ratio = np.ones(3)
    return {
        "size": f"{width}x{height}",
        "bg_rgb": bg.round(1),
        "ratio_b": round(float(ratio[2]), 2),
        "ratio_rg": round(float(ratio[:2].mean()), 2),
        "premultiplied": bool(ratio.mean() < 0.8),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", default=ASSETS)
    parser.add_argument("--count", type=int, default=6)
    parser.add_argument("--all", action="store_true")
    opts = parser.parse_args()

    clips = sorted(os.path.join(opts.assets, name) for name in os.listdir(opts.assets) if name.endswith(".mp4"))
    if not clips:
        print(f"FAIL 找不到动画文件：{opts.assets}")
        return 1
    sample = clips if opts.all else random.Random(20261204).sample(clips, min(opts.count, len(clips)))

    catalog = os.path.join(opts.assets, "catalog.json")
    width = height = None
    if os.path.exists(catalog):
        import json
        meta = json.load(open(catalog, encoding="utf-8"))
        # 打包帧是「左 RGB + 右 alpha」并排，所以解码宽度是内容宽度的两倍。
        width, height = int(meta.get("width", 0)) * 2, int(meta.get("height", 0))
    if not width or not height:
        width, height = 1280, 360
        print(f"提示：没读到 catalog 尺寸，按 {width}x{height} 解析")

    bad = []
    if True:
        for clip in sample:
            item = measure(read_frame(clip, width, height))
            name = os.path.basename(clip)
            dark = float(np.mean(item["bg_rgb"])) < 8
            bleed = item["ratio_b"] < 0.9
            print(f"{name}  size={item['size']}  bg_rgb={item['bg_rgb']}  ratio_b={item['ratio_b']}  "
                  f"ratio_rg={item['ratio_rg']}  premultiplied={item['premultiplied']}"
                  f"{'  ← 没做颜色扩张' if dark else ''}{'  ← 蓝色被拖黑' if bleed else ''}")
            if dark or bleed or item["premultiplied"]:
                bad.append(name)

    print(f"\n抽样 {len(sample)} 段，{len(bad)} 段需要重导" if bad else f"\n抽样 {len(sample)} 段，全部通过")
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
