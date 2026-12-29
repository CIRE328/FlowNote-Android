#!/usr/bin/env python3
"""生成 `app/src/main/res/xml/locales_config.xml`。

语言目录与运行时 `LocaleCatalog` 同源（来自 JDK/ICU 的可用语言集合），
过滤脚本/变体/扩展语言后输出基础语言 tag，并补充常见地区/文字变体。
"""
from __future__ import annotations

import pathlib
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "main" / "res" / "xml" / "locales_config.xml"

JAVA_SRC = r"""
import java.util.*;
public class LocaleDump {
  public static void main(String[] args) {
    Set<String> tags = new TreeSet<>();
    for (Locale l : Locale.getAvailableLocales()) {
      String lang = l.getLanguage();
      if (lang.isEmpty() || lang.equals("und") || lang.equals("root") ||
          lang.equals("zxx") || lang.equals("mul") || lang.equals("mis")) continue;
      if (!lang.matches("[a-z]{2,3}")) continue;
      if (!l.getScript().isEmpty() || !l.getVariant().isEmpty()) continue;
      String t = l.toLanguageTag();
      if (t.contains("-u-") || t.contains("-x-") || t.contains("#")) continue;
      tags.add(lang);
    }
    for (String extra : new String[]{
        "zh-TW", "zh-HK", "zh-MO", "zh-Hans", "zh-Hant",
        "en-GB", "en-AU", "en-CA", "en-IN",
        "pt-PT", "es-419", "fr-CA", "sr-Latn", "sr-Cyrl", "uz-Arab", "uz-Cyrl"
    }) tags.add(extra);
    for (String t : tags) System.out.println(t);
  }
}
"""


def dump_locales() -> list[str]:
    with tempfile.TemporaryDirectory() as tmp:
        src = pathlib.Path(tmp) / "LocaleDump.java"
        src.write_text(JAVA_SRC, encoding="utf-8")
        out = subprocess.run(["java", str(src)], capture_output=True, text=True, check=True)
        return [line.strip() for line in out.stdout.splitlines() if line.strip()]


def main() -> int:
    try:
        tags = dump_locales()
    except Exception as exc:
        print(f"[gen_locales_config] 调用 java 失败（需要 JDK 11+）：{exc}")
        return 1
    root = ET.Element("locale-config", {"xmlns:android": "http://schemas.android.com/apk/res/android"})
    for tag in tags:
        ET.SubElement(root, "locale", {"android:name": tag})
    ET.indent(root, space="    ")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    xml = '<?xml version="1.0" encoding="utf-8"?>\n' + ET.tostring(root, encoding="unicode") + "\n"
    OUT.write_text(xml, encoding="utf-8")
    print(f"[gen_locales_config] 已生成 {OUT.relative_to(ROOT)}（{len(tags)} 种语言）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
