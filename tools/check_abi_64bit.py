#!/usr/bin/env python3
"""64 位 ABI 守卫：确认构建产物 APK 里只带 64 位原生库。

规则（对应 app/build.gradle.kts 的 ndk.abiFilters 与 splits.abi.include）：
1. 每个 APK 的 lib/<abi>/ 只允许出现 arm64-v8a、x86_64；
2. 每次检查的全部 APK 合起来必须同时覆盖 arm64-v8a（真机）与 x86_64（模拟器调试）；
3. 出现 armeabi-v7a / x86 等 32 位目录即失败。

用法：
    python3 tools/check_abi_64bit.py                 # 默认扫描 debug + release 产物目录
    python3 tools/check_abi_64bit.py <apk或目录>...   # 显式指定
"""
import pathlib
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
ALLOWED = {"arm64-v8a", "x86_64"}
REQUIRED_ACROSS_APKS = {"arm64-v8a", "x86_64"}
DEFAULT_DIRS = [
    ROOT / "app" / "build" / "outputs" / "apk" / "debug",
    ROOT / "app" / "build" / "outputs" / "apk" / "release",
]


def collect_apks(args):
    paths = [pathlib.Path(a) for a in args] if args else [d for d in DEFAULT_DIRS if d.is_dir()]
    apks = []
    for p in paths:
        if p.is_dir():
            apks.extend(sorted(p.glob("*.apk")))
        elif p.is_file():
            apks.append(p)
        else:
            print(f"[check_abi_64bit] 路径不存在：{p}")
    return apks


def apk_abis(apk):
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
    return sorted({n.split("/")[1] for n in names if n.startswith("lib/") and n.count("/") >= 2})


def main():
    apks = collect_apks(sys.argv[1:])
    if not apks:
        print("[check_abi_64bit] 找不到 APK：请先执行 :app:assembleDebug / :app:assembleRelease，或显式传入 APK 路径。")
        return 1

    failed = 0
    union = set()
    for apk in apks:
        try:
            abis = apk_abis(apk)
        except zipfile.BadZipFile:
            print(f"[FAIL] {apk.name}: 不是有效的 APK / ZIP")
            failed += 1
            continue
        union.update(abis)
        problems = []
        if not abis:
            problems.append("没有任何 lib/<abi>/ 原生库")
        bad = [a for a in abis if a not in ALLOWED]
        if bad:
            problems.append("出现非 64 位 ABI：" + ", ".join(bad))
        print(f"[{'OK' if not problems else 'FAIL'}] {apk.name}: ABIs = {', '.join(abis) if abis else '(无)'}")
        for msg in problems:
            print(f"       - {msg}")
        if problems:
            failed += 1

    missing = sorted(REQUIRED_ACROSS_APKS - union)
    if missing:
        print(f"[FAIL] 全部产物缺少必需的 ABI：{', '.join(missing)}（应同时产出 arm64-v8a 与 x86_64）")
        failed += 1

    if failed:
        print(f"\n[check_abi_64bit] {failed} 项不符合 64 位 ABI 约束。")
        return 1
    print(f"[check_abi_64bit] OK：{len(apks)} 个 APK 只含 64 位 ABI（arm64-v8a / x86_64）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
