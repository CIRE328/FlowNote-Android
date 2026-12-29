#!/usr/bin/env python3
"""导入机器翻译 / 人工校对结果并生成 values-<locale>/strings.xml。

用法：python tools/i18n_import.py <locale-tag> <translations.json>
  translations.json：{"string_key": "译文", ...}
  - 仅写入译文里提供的 key；缺失 key 运行时按 D1 自动回退英文。
  - 自动校验 %1$s / %s 占位符与原 key 一致，不一致直接失败不落盘。
  - 输出前转义 XML 特殊字符；写入后请再跑 tools/i18n_coverage.py 生成覆盖表。
"""
from __future__ import annotations

import json
import pathlib
import re
import sys
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
PLACEHOLDER_RE = re.compile(r"%\d+\$[sd]|%[sd]")


def qualifier(tag: str) -> str:
    parts = tag.split("-")
    out = ["values", parts[0]]
    for p in parts[1:]:
        out.append("r" + p if len(p) == 2 and p.isupper() else p)
    return "-".join(out)


def main() -> int:
    if len(sys.argv) < 3:
        print(__doc__)
        return 1
    tag = sys.argv[1]
    src = pathlib.Path(sys.argv[2])
    translations = json.loads(src.read_text(encoding="utf-8"))
    if not isinstance(translations, dict):
        print("[i18n_import] JSON 顶层必须是对象")
        return 1
    base_root = ET.parse(RES / "values" / "strings.xml").getroot()
    base = {n.attrib["name"]: "".join(n.itertext()) for n in base_root.findall("string")}
    errors: list[str] = []
    for key, value in translations.items():
        if key not in base:
            errors.append(f"未知 key：{key}")
            continue
        if sorted(PLACEHOLDER_RE.findall(base[key])) != sorted(PLACEHOLDER_RE.findall(str(value))):
            errors.append(f"占位符不一致：{key}")
    if errors:
        for e in errors:
            print("[i18n_import]", e)
        return 1
    out_dir = RES / qualifier(tag)
    out_dir.mkdir(parents=True, exist_ok=True)
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for key in sorted(translations):
        value = escape(str(translations[key])).replace('"', "&quot;").replace("'", "&apos;")
        lines.append(f'    <string name="{key}">"{value}"</string>')
    lines.append("</resources>")
    (out_dir / "strings.xml").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"[i18n_import] 已写入 {out_dir.relative_to(ROOT)}（{len(translations)}/{len(base)} 条），请运行 i18n_coverage.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
