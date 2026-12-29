#!/usr/bin/env python3
"""用翻译端点把规则启发式词表扩展到全部已翻译语言（生成 GeneratedLanguageLexicon.kt）。

用法：
  python tools/gen_language_lexicon.py                 # 为覆盖表中所有语言补齐
  python tools/gen_language_lexicon.py --langs th,vi,tr
  python tools/gen_language_lexicon.py --workers 3

生成结果按语言存放，运行时 LanguageLexicon 取中英原词表 + 当前界面语言本地词表，
避免把 100+ 种语言的短词全部并集匹配造成误命中。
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
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import i18n_mt  # noqa: E402

OUT = ROOT / "app" / "src" / "main" / "kotlin" / "com" / "flownote" / "learning" / "model" / "GeneratedLanguageLexicon.kt"

CATEGORIES: list[tuple[str, list[str]]] = [
    ("uncertain", ["maybe", "perhaps", "probably", "possibly", "might", "may be", "unsure",
                   "not sure", "uncertain", "i think", "guess", "likely"]),
    ("question", ["why", "how", "what", "which", "whether", "is it", "are there",
                  "could it", "should it", "when", "where"]),
    ("contrast", ["but", "however", "although", "though", "actually", "in fact",
                  "on the other hand", "instead", "whereas", "note that", "careful",
                  "easily confused", "it seems"]),
    ("process", ["step", "process", "algorithm", "formula", "method", "procedure",
                 "update", "iterate", "first", "then", "finally"]),
    ("definition", ["refers to", "is defined as", "defined as", "means", "definition", "meaning"]),
    ("stopWords", ["the", "and", "for", "with", "that", "this", "these", "those", "from",
                   "have", "has", "had", "are", "was", "were", "will", "would", "can",
                   "could", "should", "about", "into", "over", "under", "than", "then",
                   "when", "where", "which", "what", "who", "how", "why", "not", "but",
                   "you", "your", "they", "them", "their", "its", "our", "we", "use",
                   "used", "using", "also", "such", "there", "here", "more", "most",
                   "some", "any", "all", "one", "two", "each", "other"]),
]

_lock = threading.Lock()


def log(msg: str) -> None:
    with _lock:
        print(msg, flush=True)


def translate_words(tag: str, texts: list[str]) -> list[str]:
    # 按 URL 长度分批，空结果/异常逐条重试，最后回退英文原词
    batches: list[list[int]] = []
    cur: list[int] = []
    cur_len = 0
    for i, t in enumerate(texts):
        n = len(urllib.parse.quote_plus(t)) + 3
        if cur and cur_len + n > 3000:
            batches.append(cur)
            cur = []
            cur_len = 0
        cur.append(i)
        cur_len += n
    if cur:
        batches.append(cur)
    out = list(texts)
    for batch in batches:
        qs = [texts[i] for i in batch]
        try:
            res = i18n_mt.call_translate(tag, qs)
        except Exception:
            res = [""] * len(qs)
        if res is None:
            res = [""] * len(qs)
        for pos, idx in enumerate(batch):
            raw = res[pos] if pos < len(res) else ""
            if not raw.strip():
                for _ in range(2):
                    time.sleep(0.25)
                    try:
                        one = i18n_mt.call_translate(tag, [texts[idx]])
                    except Exception:
                        one = None
                    if one and one[0].strip():
                        raw = one[0]
                        break
            clean = clean_term(raw)
            if clean:
                out[idx] = clean
        time.sleep(0.05)
    return out


def clean_term(raw: str) -> str:
    s = raw.strip()
    s = s.replace("’", "'").replace("‘", "'")
    s = re.sub(r"^[„“\"'(\[{【]+|[”\"')\]}】.,;:!?。，；：！？]+$", "", s).strip()
    s = re.sub(r"\s+", " ", s).lower()
    if not s:
        return ""
    if re.fullmatch(r"[\W_]+", s):
        return ""
    if len(s) < 2:
        return ""
    # 翻译端点偶尔把整句解释加回来，限制长度避免无意义长条目
    if len(s) > 40:
        return ""
    return s


def build_locale(tag: str) -> tuple[str, str]:
    if tag in ("en-US", "zh-CN"):
        return tag, "skip"
    sections: list[str] = []
    for _name, words in CATEGORIES:
        translated = translate_words(tag, words)
        # 去重、过滤与原英文相同的短词以外无意义项
        cleaned: list[str] = []
        seen = set()
        for w in translated:
            w = clean_term(w)
            if not w or w in seen:
                continue
            seen.add(w)
            cleaned.append(w)
        sections.append("|".join(cleaned))
    return tag, "\t".join(sections)


def kotlin_literal(s: str) -> str:
    s = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")
    s = s.replace('"', '\\"')
    return '"' + s + '"'


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--langs", default="")
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    if args.langs:
        tags = [t.strip() for t in args.langs.split(",") if t.strip()]
    else:
        cov = (ROOT / "app/src/main/kotlin/com/flownote/learning/model/GeneratedLocaleCoverage.kt").read_text(encoding="utf-8")
        tags = re.findall(r'"([^"]+)" to \d+', cov)
    results: dict[str, str] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        futures = {pool.submit(build_locale, tag): tag for tag in tags}
        for fut in concurrent.futures.as_completed(futures):
            tag = futures[fut]
            try:
                tag, data = fut.result()
                results[tag] = data
                log(f"[gen_language_lexicon] {tag}: {data.count('|')} terms")
            except Exception as e:
                log(f"[gen_language_lexicon] {tag}: ERROR {e}")

    # 保留已有生成文件里本次未重跑的语言
    existing: dict[str, str] = {}
    if OUT.is_file():
        text = OUT.read_text(encoding="utf-8")
        for m in re.finditer(r'^\s*"([^"]+)" to ("(?:[^"\\]|\\.)*"),?$', text, re.MULTILINE):
            existing[m.group(1)] = json.loads(m.group(2))
    existing.update(results)

    lines = [
        "// 由 tools/gen_language_lexicon.py 生成，请勿手工修改。",
        "package com.flownote.learning.model",
        "",
        "import java.util.Locale",
        "",
        "data class LexiconSet(",
        "    val uncertain: List<String>,",
        "    val question: List<String>,",
        "    val contrast: List<String>,",
        "    val process: List<String>,",
        "    val definition: List<String>,",
        "    val stopWords: List<String>",
        ")",
        "",
        "object GeneratedLanguageLexicon {",
        "    // 每语言一行：uncertain\\tquestion\\tcontrast\\tprocess\\tdefinition\\tstopWords（词之间 | 分隔）",
        "    private val raw: Map<String, String> = mapOf(",
    ]
    for tag in sorted(existing):
        lines.append(f"        {kotlin_literal(tag)} to {kotlin_literal(existing[tag])},")
    lines += [
        "    )",
        "    private val parsed: Map<String, LexiconSet> by lazy {",
        "        raw.mapValues { (_, v) ->",
        "            val parts = v.split('\\t')",
        "            fun list(i: Int): List<String> = parts.getOrNull(i).orEmpty().split('|').filter { it.isNotEmpty() }",
        "            LexiconSet(list(0), list(1), list(2), list(3), list(4), list(5))",
        "        }",
        "    }",
        "    fun forTag(tag: String): LexiconSet? {",
        "        val normalized = normalizeLanguage(tag)",
        "        if (normalized.isEmpty()) return null",
        "        parsed[normalized]?.let { return it }",
        "        val lang = Locale.forLanguageTag(normalized).language",
        "        return parsed[lang]",
        "    }",
        "}",
        "",
    ]
    OUT.write_text("\n".join(lines), encoding="utf-8")
    log(f"[gen_language_lexicon] 已生成 {OUT.relative_to(ROOT)}（{len(existing)} 种语言）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
