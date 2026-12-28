#!/usr/bin/env python3
"""UI 分层守卫：把 docs/ui-conventions.md 的三条硬约束变成可执行检查。

1. ui/** 不得出现 *Store. / *Service. / AIService 调用（android.provider.MediaStore 是系统常量，排除）。
2. ui/** 不得出现 viewModelScope；业务协程只由 ViewModel 启动。
3. ui/**/*Content.kt 不得引用 ViewModel（只接收 UiState + actions）。

尚未迁移完成的文件登记在 PENDING：只告警、不阻断；新出现的违规一律失败退出。
不依赖第三方库，CI 用 python3 直接执行。
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
UI = ROOT / "app" / "src" / "main" / "kotlin" / "com" / "flownote" / "learning" / "ui"

# 尚未完成阶段 2 迁移的文件（告警不失败）；迁移完成后必须从这里删除。
PENDING = {}

STORE_SERVICE_RE = re.compile(r"\b[A-Z][A-Za-z]*(Store|Service)\.")
CONTENT_VM_RE = re.compile(r"FlowNoteViewModel|viewModel\s*\(")

# 注释行不参与检查，避免文档里提到类名造成误报。
def is_comment(line: str) -> bool:
    s = line.strip()
    return s.startswith("//") or s.startswith("*") or s.startswith("/*")


def check_file(path: pathlib.Path) -> list[tuple[int, str, str]]:
    violations: list[tuple[int, str, str]] = []
    text = path.read_text(encoding="utf-8")
    for no, line in enumerate(text.splitlines(), start=1):
        if is_comment(line):
            continue
        for m in STORE_SERVICE_RE.finditer(line):
            if m.group(0) == "MediaStore.":
                continue
            violations.append((no, "store-service", line.strip()))
        if "viewModelScope" in line:
            violations.append((no, "viewModelScope", line.strip()))
        if path.name.endswith("Content.kt") and CONTENT_VM_RE.search(line):
            violations.append((no, "content-vm", line.strip()))
    return violations


def main() -> int:
    if not UI.is_dir():
        print(f"[check_ui_layer] 找不到 ui 目录：{UI}")
        return 1
    failed = 0
    pending = 0
    for path in sorted(UI.rglob("*.kt")):
        hits = check_file(path)
        if not hits:
            continue
        rel = path.relative_to(UI).as_posix()
        allowed = PENDING.get(path.name, set())
        for no, rule, src in hits:
            tag = "PENDING" if rule in allowed else "FAIL"
            print(f"[{tag}] ui/{rel}:{no} [{rule}] {src[:140]}")
            if tag == "PENDING":
                pending += 1
            else:
                failed += 1
    if failed:
        print(f"\n[check_ui_layer] 发现 {failed} 处分层违规（另有 {pending} 处待迁移）。")
        print("修复方式见 docs/ui-conventions.md；迁移完成后请同步删除 check_ui_layer.py 里的 PENDING 条目。")
        return 1
    print(f"[check_ui_layer] OK：无新增违规（待迁移 {pending} 处）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
