#!/usr/bin/env python3
"""用公开翻译端点批量生成各语言机器翻译初稿（D2 流水线）。

用法：
  python tools/i18n_mt.py --langs de,fr,ja      # 只翻译指定 locale tag
  python tools/i18n_mt.py --all                # 翻译 locales_config.xml 中全部语言
  python tools/i18n_mt.py --all --workers 4
  python tools/i18n_mt.py --all --resume       # 已完整的语言跳过

说明：
  - 源文案为默认资源 values/strings.xml（英文基线）；
  - 翻译前保护占位符 %1$s、字面量转义 \\n / \\uXXXX、品牌词 FlowNote/Relay；
  - 每条语言必须全部 key 占位符校验通过才写入 values-<qualifier>/strings.xml；
    若个别文案翻译后占位符无法恢复，该 key 回填英文并在结束时报告；
  - 端点不支持的语言返回 400，会被跳过（保持回退英文 + 不完善提示）；
  - 写入后请执行 python tools/i18n_coverage.py 重新生成覆盖表。
"""
from __future__ import annotations

import argparse
import concurrent.futures
import json
import pathlib
import re
import sys
import threading
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
LOCALE_CONFIG = RES / "xml" / "locales_config.xml"
BASE_URL = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
PLACEHOLDER_RE = re.compile(r"%\d+\$[sd]|%[sd]")
ESCAPE_RE = re.compile(r"\\u[0-9a-fA-F]{4}|\\[ntr]")
PROTECT_TERMS = ["FlowNote", "Relay", "ZH→EN", "EN→ZH"]
MAX_QUERY_CHARS = 3600

_print_lock = threading.Lock()


def log(msg: str) -> None:
    with _print_lock:
        print(msg, flush=True)


def qualifier(tag: str) -> str:
    parts = tag.split("-")
    out = ["values"]
    if len(parts) > 1 and (
        (len(parts[1]) == 4 and parts[1][0].isalpha())  # script: sr-Latn -> b+sr+Latn
        or (len(parts[1]) == 3 and parts[1].isdigit())   # UN M.49: es-419 -> b+es+419
    ):
        out.append("b+" + "+".join(parts))
        return "-".join(out)
    out.append(parts[0])
    for p in parts[1:]:
        out.append("r" + p if len(p) == 2 and p.isupper() else p)
    return "-".join(out)


def qualifier_tag(dir_name: str) -> str | None:
    """values-zh-rCN -> zh-CN; values-b+sr+Latn -> sr-Latn (供 coverage 脚本复用)。"""
    if dir_name == "values":
        return "en-US"
    if not dir_name.startswith("values-"):
        return None
    rest = dir_name[len("values-"):]
    if rest.startswith("b+"):
        return "-".join(rest[2:].split("+"))
    parts = rest.split("-")
    out = [parts[0]]
    for p in parts[1:]:
        out.append(p[1:] if p.startswith("r") and len(p) == 3 else p)
    return "-".join(out)


def parse_base() -> dict[str, tuple[str, bool]]:
    """返回 key -> (去掉外层引号的英文文本, 是否带外层引号)。"""
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    result: dict[str, tuple[str, bool]] = {}
    for node in root.findall("string"):
        name = node.attrib.get("name")
        if not name:
            continue
        raw = "".join(node.itertext())
        quoted = len(raw) >= 2 and raw.startswith('"') and raw.endswith('"')
        text = raw[1:-1] if quoted else raw
        result[name] = (text, quoted)
    return result


def protect(text: str) -> tuple[str, list[tuple[str, str]]]:
    # 引号/撇号先还原成普通字符再交给翻译，输出时统一重新转义；
    # 占位符、字面量转义和品牌词用带括号的 token 保护，避免与相邻单词粘连被翻译吞掉。
    text = text.replace('\\"', '"').replace("\\'", "'")
    tokens: list[tuple[str, str]] = []

    def add(value: str) -> str:
        # {{n}} 形态在拉丁/西里尔/阿拉伯/藏语/印度诸语等语种下都能被翻译端点原样保留
        token = "{{" + str(len(tokens)) + "}}"
        tokens.append((token, value))
        return token

    text = PLACEHOLDER_RE.sub(lambda m: add(m.group(0)), text)
    text = ESCAPE_RE.sub(lambda m: add(m.group(0)), text)
    for term in PROTECT_TERMS:
        text = re.sub(re.escape(term), lambda m: add(m.group(0)), text)
    return text, tokens


def normalize_digits(text: str) -> str:
    """把任意 Unicode 十进制数字（阿萨姆、天城文、桑塔利、全角等）归一回 ASCII。"""
    chars = []
    for ch in text:
        if ch.isdigit():
            try:
                chars.append(str(unicodedata.decimal(ch)))
            except (TypeError, ValueError):
                chars.append(ch)
        else:
            chars.append(ch)
    return "".join(chars)


def restore(text: str, tokens: list[tuple[str, str]]) -> str | None:
    out = normalize_digits(text)
    for token, value in tokens:
        number = token.strip("{}")
        # 端点偶尔会在花括号/数字间插入空白，或把花括号全角化；这里容忍这些差异。
        pattern = rf"[{{｛]\s*[{{｛]?\s*{number}\s*[}}｝]\s*[}}｝]?"
        out, n = re.subn(pattern, lambda _m, v=value: v, out)
        if n == 0:
            return None
    return out


def call_translate(target: str, texts: list[str], retries: int = 4) -> list[str] | None:
    query = urllib.parse.urlencode([("q", t) for t in texts])
    url = f"{BASE_URL}&sl=en&tl={urllib.parse.quote(target)}&{query}"
    last_error = ""
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=25) as resp:
                body = resp.read().decode("utf-8")
            data = json.loads(body)
            if isinstance(data, str):
                data = [data]
            if isinstance(data, list) and len(data) == len(texts):
                return [str(x) for x in data]
            last_error = f"bad shape {body[:120]}"
        except urllib.error.HTTPError as e:
            if e.code == 400:
                return None  # 端点不支持该语言
            last_error = f"HTTP {e.code}"
            if e.code in (429, 500, 502, 503, 504):
                time.sleep(1.5 * (attempt + 1) + (attempt * attempt))
                continue
            time.sleep(0.6 * (attempt + 1))
        except Exception as e:  # network/timeout
            last_error = str(e)
            time.sleep(0.8 * (attempt + 1) + attempt)
    raise RuntimeError(f"translate failed for {target}: {last_error}")


def existing_complete(tag: str, total: int) -> bool:
    d = RES / qualifier(tag)
    f = d / "strings.xml"
    if not f.is_file():
        return False
    try:
        root = ET.parse(f).getroot()
        return len(root.findall("string")) >= total
    except Exception:
        return False


def translate_language(tag: str, base: dict[str, tuple[str, bool]], force: bool) -> tuple[str, str]:
    if tag in ("en-US", "zh-CN"):
        return tag, "skip-builtin"
    if not force and existing_complete(tag, len(base)):
        return tag, "skip-existing"
    keys = sorted(base)
    prepared: list[tuple[str, str, list[tuple[str, str]]]] = []
    for key in keys:
        inner, _ = base[key]
        prot, tokens = protect(inner)
        prepared.append((key, prot, tokens))

    # 按 URL 长度分组
    batches: list[list[int]] = []
    current: list[int] = []
    current_len = 0
    for idx, (_, prot, _) in enumerate(prepared):
        item_len = len(urllib.parse.quote_plus(prot)) + 3
        if current and current_len + item_len > MAX_QUERY_CHARS:
            batches.append(current)
            current = []
            current_len = 0
        current.append(idx)
        current_len += item_len
    if current:
        batches.append(current)

    translated: dict[str, str] = {}
    fallback_keys: list[str] = []
    for batch in batches:
        texts = [prepared[i][1] for i in batch]
        results = call_translate(tag, texts)
        if results is None:
            return tag, "unsupported"
        # 端点偶发在 200 响应里返回空串或改写 token：先整批重试，仍失败则逐条重试
        for _attempt in range(3):
            bad_positions = []
            for pos, (idx, raw) in enumerate(zip(batch, results)):
                key, source_text, tokens = prepared[idx]
                ok = (raw.strip() or not source_text.strip()) and restore(raw, tokens) is not None
                if not ok:
                    bad_positions.append(pos)
            if not bad_positions:
                break
            time.sleep(0.35)
            for pos in bad_positions:
                idx = batch[pos]
                single = call_translate(tag, [prepared[idx][1]])
                if single:
                    results[pos] = single[0]
        for idx, raw in zip(batch, results):
            key, _, tokens = prepared[idx]
            restored = restore(raw, tokens)
            if restored is None or not restored.strip():
                fallback_keys.append(key)
                restored = base[key][0]
            translated[key] = restored
        time.sleep(0.05)

    out_dir = RES / qualifier(tag)
    out_dir.mkdir(parents=True, exist_ok=True)
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for key in keys:
        value = translated.get(key)
        if value is None or not value.strip():
            value = base[key][0]
        value = escape(value)
        value = value.replace("\\", "\u0001").replace('"', '\\"').replace("'", "\\'").replace("\u0001", "\\")
        lines.append(f'    <string name="{key}">"{value}"</string>')
    lines.append("</resources>")
    (out_dir / "strings.xml").write_text("\n".join(lines) + "\n", encoding="utf-8")
    note = f"done batches={len(batches)}" + (f" fallback={len(fallback_keys)}" if fallback_keys else "")
    if fallback_keys:
        note += " keys=" + ",".join(fallback_keys[:8]) + ("..." if len(fallback_keys) > 8 else "")
    return tag, note


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--langs", default="")
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--workers", type=int, default=3)
    parser.add_argument("--force", action="store_true")
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args()

    base = parse_base()
    if args.langs:
        tags = [t.strip() for t in args.langs.split(",") if t.strip()]
    elif args.all:
        root = ET.parse(LOCALE_CONFIG).getroot()
        tags = [e.attrib["{http://schemas.android.com/apk/res/android}name"] for e in root.findall("locale")]
    else:
        parser.print_help()
        return 1

    # 默认跳过已有完整资源的语言；--force 覆盖，--resume 与默认行为一致（显式保留参数）
    force = args.force
    results: list[tuple[str, str]] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        futures = {
            pool.submit(translate_language, tag, base, force): tag
            for tag in tags
            if not (args.resume and existing_complete(tag, len(base)))
        }
        for fut in concurrent.futures.as_completed(futures):
            tag = futures[fut]
            try:
                tag, note = fut.result()
                results.append((tag, note))
                log(f"[i18n_mt] {tag}: {note}")
            except Exception as e:
                results.append((tag, f"ERROR {e}"))
                log(f"[i18n_mt] {tag}: ERROR {e}")

    done = sum(1 for _, n in results if n.startswith("done"))
    skipped = sum(1 for _, n in results if n.startswith("skip"))
    unsupported = [t for t, n in results if n == "unsupported"]
    errors = [t for t, n in results if n.startswith("ERROR")]
    log(f"[i18n_mt] 完成 {done}，跳过 {skipped}，不支持 {len(unsupported)}，失败 {len(errors)}")
    if unsupported:
        log("[i18n_mt] 端点不支持（保持英文回退）：" + ", ".join(sorted(unsupported)))
    if errors:
        log("[i18n_mt] 失败语言：" + ", ".join(sorted(errors)))
    return 0 if not errors else 2


if __name__ == "__main__":
    sys.exit(main())
