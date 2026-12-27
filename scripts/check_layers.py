#!/usr/bin/env python3
"""包级依赖规则检查：保证「只能向下依赖」的分层不被破坏。

用法：python scripts/check_layers.py   （违规退出码 1，可直接接在构建前）

分层（自上而下，上层只能依赖下层）：
    ui      模块 App 界面（仅 App 进程）
    core    主题引擎与各功能模块（仅微信进程）
    bridge  进程间桥（ConfigClient 微信侧 / ConfigReceiver App 侧）
    theme   主题包解析与像素化快照
    contract 契约：广播常量、Config、EffectFlags（任何层都可依赖）

根包 com.yutheme 是组装根（Xposed 入口 / Application），不受限制。
行尾加 `// layer:allow` 可豁免单行（仅用于字符串形式的类名 / 反射）。
ui 与 bridge 之间通过根包 App 注入（bridge.ConfigSource），所以 ui 无需直接依赖 bridge。
规则改动必须同步 docs/04-架构与接口.md。
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "app/src/main/java/com/yutheme"
LAYERS = ("contract", "theme", "bridge", "core", "ui")
ALLOWED = {
    "contract": set(),
    "theme": {"contract"},
    "bridge": {"contract"},
    "core": {"contract", "theme", "bridge"},
    "ui": {"contract", "theme", "bridge"},
}
REF = re.compile(r"\bcom\.yutheme\.(" + "|".join(LAYERS) + r")\.")


def main() -> int:
    bad = []
    edges = {k: set() for k in LAYERS}
    for f in sorted(ROOT.rglob("*.kt")):
        rel = f.relative_to(ROOT).as_posix()
        layer = rel.split("/", 1)[0] if "/" in rel else ""
        if layer not in LAYERS:
            continue
        for no, line in enumerate(f.read_text(encoding="utf-8").splitlines(), 1):
            if line.lstrip().startswith(("//", "*", "/*")) or "layer:allow" in line:
                continue  # 注释行，或显式豁免的字符串常量（如接收器类名）
            for m in REF.finditer(line):
                dep = m.group(1)
                if dep == layer:
                    continue
                edges[layer].add(dep)
                if dep not in ALLOWED[layer]:
                    bad.append(f"{rel}:{no}  {layer} -> {dep}  | {line.strip()[:90]}")
    for k in LAYERS:
        print(f"  {k:9s} -> {', '.join(sorted(edges[k])) or '-'}")
    if bad:
        print("\n分层违规（上层不得被下层引用）：")
        print("\n".join("  " + b for b in bad))
        return 1
    print("\n分层检查通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
