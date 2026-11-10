#!/usr/bin/env python3
"""Generate simple cat-face launcher icons (pure Python PNG writer, no deps)."""
import struct, zlib, os

BASE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'res')

def write_png(path, w, h, rows):
    def chunk(tag, data):
        c = struct.pack('>I', len(data)) + tag + data
        return c + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    raw = b''
    for row in rows:
        raw += b'\x00'
        for r, g, b, a in row:
            raw += bytes((r, g, b, a))
    ihdr = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b'')
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'wb') as f:
        f.write(png)

def fill_triangle(img, W, H, p1, p2, p3, color):
    (x1, y1), (x2, y2), (x3, y3) = p1, p2, p3
    minx, maxx = max(0, int(min(x1, x2, x3))), min(W - 1, int(max(x1, x2, x3)))
    miny, maxy = max(0, int(min(y1, y2, y3))), min(H - 1, int(max(y1, y2, y3)))
    def area(a, b, c_):
        return abs((b[0] - a[0]) * (c_[1] - a[1]) - (c_[0] - a[0]) * (b[1] - a[1]))
    A = area(p1, p2, p3)
    if A == 0:
        return
    for y in range(miny, maxy + 1):
        for x in range(minx, maxx + 1):
            p = (x, y)
            if abs(area(p, p2, p3) + area(p1, p, p3) + area(p1, p2, p) - A) < max(2.0, A * 0.02):
                img[y][x] = color

def fill_circle(img, W, H, cx, cy, r, color):
    r = max(0, int(r))
    for y in range(max(0, int(cy) - r), min(H, int(cy) + r + 1)):
        for x in range(max(0, int(cx) - r), min(W, int(cx) + r + 1)):
            if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                img[y][x] = color

def draw_cat(w, h, round_mask=False):
    SS = 4
    W, H = w * SS, h * SS
    bg = (255, 233, 214, 255)
    img = [[bg] * W for _ in range(H)]
    cx, cy = W * 0.5, H * 0.58
    r = W * 0.36
    ear = (255, 201, 163, 255)
    inner = (255, 158, 181, 255)
    face = (255, 255, 255, 255)
    eye = (74, 59, 50, 255)
    nose = (255, 158, 181, 255)
    whisk = (155, 139, 128, 255)
    blush = (255, 179, 193, 180)
    # ears
    fill_triangle(img, W, H,
                  (cx - r * 0.75, cy - r * 0.55), (cx - r * 0.35, cy - r * 1.05), (cx + r * 0.05, cy - r * 0.5), ear)
    fill_triangle(img, W, H,
                  (cx + r * 0.75, cy - r * 0.55), (cx + r * 0.35, cy - r * 1.05), (cx - r * 0.05, cy - r * 0.5), ear)
    fill_triangle(img, W, H,
                  (cx - r * 0.62, cy - r * 0.55), (cx - r * 0.42, cy - r * 0.88), (cx - r * 0.12, cy - r * 0.52), inner)
    fill_triangle(img, W, H,
                  (cx + r * 0.62, cy - r * 0.55), (cx + r * 0.42, cy - r * 0.88), (cx + r * 0.12, cy - r * 0.52), inner)
    # face
    fill_circle(img, W, H, cx, cy, r, face)
    # eyes
    fill_circle(img, W, H, int(cx - r * 0.33), int(cy - r * 0.05), r * 0.12, eye)
    fill_circle(img, W, H, int(cx + r * 0.33), int(cy - r * 0.05), r * 0.12, eye)
    # nose
    fill_triangle(img, W, H,
                  (cx - r * 0.09, cy + r * 0.18), (cx + r * 0.09, cy + r * 0.18), (cx, cy + r * 0.26), nose)
    # whiskers
    for i in range(2):
        yy = int(cy + r * 0.02 + i * r * 0.12)
        for x in range(int(cx - r * 1.05), int(cx - r * 0.45)):
            img[yy][x] = whisk
        for x in range(int(cx + r * 0.45), int(cx + r * 1.05)):
            img[yy][x] = whisk
    # blush
    fill_circle(img, W, H, int(cx - r * 0.55), int(cy + r * 0.22), r * 0.1, blush)
    fill_circle(img, W, H, int(cx + r * 0.55), int(cy + r * 0.22), r * 0.1, blush)
    # downscale (box filter)
    out = []
    for y in range(h):
        row = []
        for x in range(w):
            rs = gs = bs = asum = 0
            for dy in range(SS):
                for dx in range(SS):
                    rr, gg, bb, aa = img[y * SS + dy][x * SS + dx]
                    rs += rr; gs += gg; bs += bb; asum += aa
            n = SS * SS
            row.append((rs // n, gs // n, bs // n, asum // n))
        out.append(row)
    if round_mask:
        cxx, cyy = w / 2.0, h / 2.0
        rr = w / 2.0
        for y in range(h):
            for x in range(w):
                if (x - cxx + 0.5) ** 2 + (y - cyy + 0.5) ** 2 > rr * rr:
                    out[y][x] = (0, 0, 0, 0)
    return out

def main():
    sizes = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for dpi, s in sizes.items():
        d = os.path.join(BASE, 'mipmap-%s' % dpi)
        write_png(os.path.join(d, 'ic_launcher.png'), s, s, draw_cat(s, s, False))
        write_png(os.path.join(d, 'ic_launcher_round.png'), s, s, draw_cat(s, s, True))
        print('generated', dpi, s)

if __name__ == '__main__':
    main()
