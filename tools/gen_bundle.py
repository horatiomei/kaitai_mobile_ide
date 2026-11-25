#!/usr/bin/env python3
"""把 assets/formats/**.ksy 打包成单个 assets/formats_bundle.json。

原因:Flutter pubspec 的目录资产不递归,子目录里的 .ksy 不会进 APK。
bundle 的 key 为相对路径(含扩展名,如 `network/pcap.ksy`),
运行时整包载入内存,供格式库浏览与引擎 import 使用。
"""
import json
from pathlib import Path

ROOT = Path(__file__).parent.parent
FMT = ROOT / "assets" / "formats"

bundle = {}
for p in sorted(FMT.rglob("*.ksy")):
    rel = p.relative_to(FMT).as_posix()
    bundle[rel] = p.read_text(encoding="utf-8")

out = {"count": len(bundle), "files": bundle}
dst = ROOT / "assets" / "formats_bundle.json"
dst.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")),
               encoding="utf-8")
print(f"formats_bundle.json: {len(bundle)} 个格式, {dst.stat().st_size:,} B")
