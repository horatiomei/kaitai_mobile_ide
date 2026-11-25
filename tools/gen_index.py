#!/usr/bin/env python3
"""生成 assets/formats_index.json(格式库清单,Flutter 资产浏览用)。"""
import json
from pathlib import Path

ROOT = Path(__file__).parent.parent
FMT = ROOT / "assets" / "formats"

items = []
for p in sorted(FMT.rglob("*.ksy")):
    items.append({
        "path": p.relative_to(FMT).as_posix(),
        "size": p.stat().st_size,
    })

out = {"count": len(items), "formats": items}
(ROOT / "assets" / "formats_index.json").write_text(
    json.dumps(out, ensure_ascii=False, indent=0), encoding="utf-8")
print(f"formats_index.json: {len(items)} 个格式")
