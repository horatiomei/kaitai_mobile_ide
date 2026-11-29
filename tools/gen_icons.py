#!/usr/bin/env python3
"""生成 legacy 启动图标(Android 7.x,API<26 回退用):与 res/drawable/ic_launcher_foreground.xml
同一设计(#141A22 底 + #4F8CFF 的 1K··· 几何),放大 1.35 倍居中以匹配 adaptive 视觉密度。
 densities: mdpi..xxxhdpi;同时输出圆形 ic_launcher_round.png。"""
from PIL import Image, ImageDraw
import os

BG = (0x14, 0x1A, 0x22, 255)
FG = (0x4F, 0x8C, 0xFF, 255)
K_POLY = [(46, 34), (54, 34), (54, 50), (70, 50), (70, 58), (54, 58), (54, 74), (46, 74)]
BAR = (30, 34, 40, 74)
DOTS = [(74, 34, 78, 40), (74, 44, 78, 50), (74, 54, 78, 60)]

def draw_icon(S, round_=False):
    img = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, S - 1, S - 1], fill=BG)
    k = S / 108 * 1.35
    def tx(x): return (x - 54) * k + S / 2
    def ty(y): return (y - 54) * k + S / 2
    d.rectangle([tx(BAR[0]), ty(BAR[1]), tx(BAR[2]), ty(BAR[3])], fill=FG)
    d.polygon([(tx(x), ty(y)) for x, y in K_POLY], fill=FG)
    for x1, y1, x2, y2 in DOTS:
        d.rectangle([tx(x1), ty(y1), tx(x2), ty(y2)], fill=FG)
    if round_:
        mask = Image.new('L', (S, S), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, S - 1, S - 1], fill=255)
        out = Image.new('RGBA', (S, S), (0, 0, 0, 0))
        out.paste(img, (0, 0), mask)
        return out
    return img

DENS = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
BASE = os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main', 'res')
for name, S in DENS.items():
    d = os.path.join(BASE, f'mipmap-{name}')
    os.makedirs(d, exist_ok=True)
    draw_icon(S).save(os.path.join(d, 'ic_launcher.png'))
    draw_icon(S, round_=True).save(os.path.join(d, 'ic_launcher_round.png'))
print('icons generated:', ', '.join(sorted(DENS)))
