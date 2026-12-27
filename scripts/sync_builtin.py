#!/usr/bin/env python3
"""内置 Aurora 主题包双份存储同步。

微信进程加载的是 AuroraBuiltin.kt 里 base64 硬编码的包字节，不是 assets 里的 zip；
assets/themes/aurora.hctheme.zip 只服务于模块 App 的主题列表 / 详情预览。
两份不一致 = App 里看到的是新版、微信里跑的是旧版。

用法：
    python scripts/sync_builtin.py            校验，不一致则退出码 1
    python scripts/sync_builtin.py --write    不一致时把 zip 重编码进 AuroraBuiltin.kt
"""
import base64
import hashlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ZIP = ROOT / "app/src/main/assets/themes/aurora.hctheme.zip"
KT = ROOT / "app/src/main/java/com/yutheme/theme/AuroraBuiltin.kt"
CHUNK = 60000

HEAD = '''package com.yutheme.theme

/**
 * Aurora 极光 内置主题包（默认内置的唯一主题；微信进程 ThemeEngine.loadBuiltinTheme 的真实加载源）。
 * 由 scripts/sync_builtin.py 根据 assets/themes/aurora.hctheme.zip 生成，勿手改。
 * 模块 APK 被隐藏应用策略屏蔽、取不到 assets 时，直接从字节解码内置 zip。
 */
internal object AuroraBuiltin {
    const val FILE_NAME = "aurora.hctheme.zip"
    private val CHUNKS = arrayOf(
'''
TAIL = '''    )
    fun zipBytes(): ByteArray =
        android.util.Base64.decode(CHUNKS.joinToString(""), android.util.Base64.NO_WRAP)
}
'''


def render(data: bytes) -> str:
    b64 = base64.b64encode(data).decode("ascii")
    body = "".join('        "%s",\n' % b64[i:i + CHUNK] for i in range(0, len(b64), CHUNK))
    return HEAD + body + TAIL


def main() -> int:
    data = ZIP.read_bytes()
    want = render(data)
    have = KT.read_text(encoding="utf-8")
    print(f"zip  sha1={hashlib.sha1(data).hexdigest()[:12]} size={len(data)}")
    if want == have:
        print("AuroraBuiltin.kt 与 assets zip 一致")
        return 0
    print("AuroraBuiltin.kt 与 assets zip 不一致")
    if "--write" in sys.argv:
        KT.write_text(want, encoding="utf-8", newline="\n")
        print("已重编码 AuroraBuiltin.kt")
        return 0
    print("运行 python scripts/sync_builtin.py --write 同步")
    return 1


if __name__ == "__main__":
    sys.exit(main())
