#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建期静态检查：禁止新增空 catch。

历史 301 个空 catch 已统一替换为 `Logs.once(site, e)`；此检查防止新代码再沉默失败。
用法：python check_empty_catches.py <src-dir>
"""
import pathlib
import re
import sys

PATTERN = re.compile(r"catch\s*\([^)]*\)\s*\{\s*\}")


def main(argv):
    if len(argv) < 2:
        print("usage: check_empty_catches.py <src-dir>", file=sys.stderr)
        return 2
    root = pathlib.Path(argv[1])
    if not root.is_dir():
        print("not a directory: %s" % root, file=sys.stderr)
        return 2
    bad = []
    for path in sorted(root.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        for match in PATTERN.finditer(text):
            line = text.count("\n", 0, match.start()) + 1
            bad.append("%s:%d" % (path.as_posix(), line))
    if bad:
        print("发现空 catch（必须改为 Logs.once / Logs.w 或明确处理）：")
        for item in bad:
            print("  " + item)
        return 1
    print("empty catch check OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
