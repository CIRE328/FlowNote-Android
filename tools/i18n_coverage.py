#!/usr/bin/env python3
"""翻译覆盖表与资源校验。

以默认资源 `values/strings.xml`（英文回退）为基准，统计每个 `values-*` 目录的
有效翻译条数（要求 key 存在且 `%1$s` 等占位符与基准完全一致），并生成应用读取的
`GeneratedLocaleCoverage.kt`。XML 不合法或占位符不一致时会以非零状态退出。

用法：python tools/i18n_coverage.py [--check]
  --check  只校验并打印报告，不重写生成文件
"""
from __future__ import annotations

import pathlib
import re
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
OUT = ROOT / "app" / "src" / "main" / "kotlin" / "com" / "flownote" / "learning" / "model" / "GeneratedLocaleCoverage.kt"
PLACEHOLDER_RE = re.compile(r"%\d+\$[sd]|%[sd]")


def locale_dir_to_tag(name: str) -> str:
    """values-zh-rCN -> zh-CN; values-pt-rBR -> pt-BR; values-en -> en; values-b+sr+Latn -> sr-Latn."""
    if name.startswith("b+"):
        return name[2:].replace("+", "-")
    parts = name.split("-")
    lang = parts[0]
    out = [lang]
    for part in parts[1:]:
        if part.startswith("r") and len(part) == 3:
            out.append(part[1:])
        elif part == "b" or len(part) == 1:
            continue
        else:
            out.append(part)
    tag = "-".join(out)
    # 与 I18nService.normalizeLanguage 约定一致：裸 en/zh 归一为 en-US/zh-CN
    if tag == "en":
        return "en-US"
    if tag == "zh":
        return "zh-CN"
    return tag


def parse_strings(path: pathlib.Path) -> dict[str, str]:
    tree = ET.parse(path)
    root = tree.getroot()
    result: dict[str, str] = {}
    for node in root.findall("string"):
        name = node.attrib.get("name")
        if not name:
            continue
        result[name] = "".join(node.itertext())
    return result


def parse_plurals(path: pathlib.Path) -> dict[str, dict[str, str]]:
    tree = ET.parse(path)
    root = tree.getroot()
    result: dict[str, dict[str, str]] = {}
    for node in root.findall("plurals"):
        name = node.attrib.get("name")
        if not name:
            continue
        items: dict[str, str] = {}
        for item in node.findall("item"):
            quantity = item.attrib.get("quantity")
            if quantity:
                items[quantity] = "".join(item.itertext())
        result[name] = items
    return result


def placeholders(value: str) -> list[str]:
    return sorted(PLACEHOLDER_RE.findall(value))


def main() -> int:
    check_only = "--check" in sys.argv
    default_file = RES / "values" / "strings.xml"
    if not default_file.is_file():
        print(f"[i18n_coverage] 缺少默认资源：{default_file}")
        return 1
    try:
        base = parse_strings(default_file)
        base_plurals = parse_plurals(default_file)
    except ET.ParseError as exc:
        print(f"[i18n_coverage] values/strings.xml XML 非法：{exc}")
        return 1
    total = len(base) + len(base_plurals)
    base_ph = {k: placeholders(v) for k, v in base.items()}
    base_plural_ph = {
        k: {q: placeholders(v) for q, v in items.items()} for k, items in base_plurals.items()
    }

    coverage: dict[str, int] = {}
    errors: list[str] = []
    for directory in sorted(RES.glob("values*")):
        if not directory.is_dir() or directory.name == "values-night":
            continue
        strings_file = directory / "strings.xml"
        if not strings_file.is_file():
            continue
        try:
            table = parse_strings(strings_file)
            plural_table = parse_plurals(strings_file)
        except ET.ParseError as exc:
            errors.append(f"{directory.name}/strings.xml XML 非法：{exc}")
            continue
        tag = locale_dir_to_tag(directory.name.removeprefix("values-")) if directory.name != "values" else "en-US"
        valid = 0
        for key, value in table.items():
            if key not in base:
                continue
            if base_ph[key] != placeholders(value):
                errors.append(f"{directory.name}: {key} 占位符不一致 {placeholders(value)} != {base_ph[key]}")
                continue
            valid += 1
        for key in base:
            if key not in table:
                errors.append(f"{directory.name}: 缺少 key {key}")
        for key, items in plural_table.items():
            if key not in base_plurals:
                continue
            expected = base_plural_ph[key]
            if set(items) != set(expected):
                errors.append(f"{directory.name}: {key} 复数形态不完整 {sorted(items)} != {sorted(expected)}")
                continue
            bad = False
            for quantity, value in items.items():
                if expected.get(quantity) != placeholders(value):
                    errors.append(
                        f"{directory.name}: {key}[{quantity}] 占位符不一致 "
                        f"{placeholders(value)} != {expected.get(quantity)}"
                    )
                    bad = True
                    break
            if not bad:
                valid += 1
        for key in base_plurals:
            if key not in plural_table:
                errors.append(f"{directory.name}: 缺少复数 key {key}")
        coverage[tag] = max(coverage.get(tag, 0), valid)

    if errors:
        for e in errors[:50]:
            print(f"[i18n_coverage] {e}")
        if len(errors) > 50:
            print(f"[i18n_coverage] ... 另有 {len(errors) - 50} 条错误")
        return 1

    lines = [
        "// 由 tools/i18n_coverage.py 生成，请勿手工修改。",
        "package com.flownote.learning.model",
        "",
        "object GeneratedLocaleCoverage {",
        f"    const val TOTAL_KEYS: Int = {total}",
        "    /** locale tag -> 通过占位符校验的有效翻译条数；未列出的语言视为 0。 */",
        "    val translatedKeys: Map<String, Int> = mapOf(",
    ]
    for tag in sorted(coverage):
        lines.append(f'        "{tag}" to {coverage[tag]},')
    lines += ["    )", "}", ""]
    content = "\n".join(lines)
    print(f"[i18n_coverage] 基准 {total} 条，覆盖：" + ", ".join(f"{t}={n}/{total}" for t, n in sorted(coverage.items())))
    if not check_only:
        OUT.write_text(content, encoding="utf-8")
        print(f"[i18n_coverage] 已生成 {OUT.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
