#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""依赖闸门：解析 Gradle 真实依赖图输出，判断 :ui 能不能看见 :protocol。

命令（有 JDK 的机器或 CI 上跑，产物喂给本脚本）:
    ./gradlew :ui:dependencies --configuration debugCompileClasspath > ui-compile.txt
    ./gradlew :ui:dependencies --configuration debugRuntimeClasspath > ui-runtime.txt
    python3 check-ui-deps.py ui-compile.txt --rule any
    python3 check-ui-deps.py ui-runtime.txt --rule direct

两种口径，别混:
    --rule any     图里出现 `project :protocol` 就红。只对 **compile** 类图有意义：
                   :domain 用 implementation(project(":protocol")) 时，:ui 的 compile
                   图里不会有 :protocol；一旦出现，说明 :domain 用 api 泄露了契约层。
    --rule direct  只看第一层直接依赖。runtime 图里 :protocol 必然作为传递依赖出现，
                   用 any 会把正确设计判死，所以 runtime 图只查 direct。

判红:
    1. 找不到 `Project ':ui'` 段（拿错模块的输出不能当证据）
    2. 一条工程内依赖都没解析出来（不能判过）
    3. 按选的口径命中 :protocol
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

HEADER = re.compile(r"^Project '(:[^']+)'$")
DEP_LINE = re.compile(r"^(?P<prefix>(?:[|+\\ -]*))(?:[+\\])--- (?P<rest>.*)$")
PROJECT_REF = re.compile(r"project (:[\w:.-]+)")


def depth_of(prefix: str) -> int:
    # Gradle 每层缩进 5 个字符（`|    ` 或 5 个空格）
    return len(prefix) // 5


def main(argv):
    if len(argv) < 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    path = Path(argv[1])
    rule = "direct"
    args = list(argv[2:])
    while args:
        token = args.pop(0)
        if token == "--rule" and args:
            rule = args.pop(0)
        else:
            print(f"未知参数: {token}", file=sys.stderr)
            return 2
    if rule not in {"any", "direct"}:
        print(f"--rule 只认 any/direct，收到 {rule}", file=sys.stderr)
        return 2

    module = None
    configuration = None
    direct = []
    transitive = []
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        header = HEADER.match(line.strip())
        if header:
            module = header.group(1)
            continue
        if configuration is None and re.match(r"^\S+Classpath - ", line.strip()):
            configuration = line.strip().split(" - ")[0]
        match = DEP_LINE.match(line)
        if not match:
            continue
        found = PROJECT_REF.search(match.group("rest"))
        if not found:
            continue
        (direct if depth_of(match.group("prefix")) == 0 else transitive).append(found.group(1))

    unique_direct = sorted(set(direct))
    unique_all = sorted(set(direct + transitive))
    print(f"输入: {path}")
    print(f"模块: {module}  配置: {configuration or '未知'}")
    print(f"直接依赖 {len(unique_direct)} 个: {unique_direct or '（无）'}")
    print(f"图中的工程依赖 {len(unique_all)} 个: {unique_all or '（无）'}")

    if module != ":ui":
        print("VERDICT 不通过：输出不是 :ui 的依赖图（找不到 `Project ':ui'` 段）")
        return 1
    if not unique_all:
        print("VERDICT 不通过：没有解析出任何工程内依赖，不能判过")
        return 1
    if rule == "any":
        forbidden = [dep for dep in unique_all if dep == ":protocol" or dep.startswith(":protocol:")]
        if forbidden:
            print(f"VERDICT 不通过：:ui 的依赖图里出现 {forbidden}（rule=any）")
            return 1
        print("VERDICT 通过：:ui 的依赖图里没有 :protocol（rule=any）")
        return 0
    forbidden = [dep for dep in unique_direct if dep == ":protocol" or dep.startswith(":protocol:")]
    if forbidden:
        print(f"VERDICT 不通过：:ui 直接依赖了 {forbidden}（rule=direct）")
        return 1
    print("VERDICT 通过：:ui 的直接依赖里没有 :protocol（rule=direct）")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
