"""Java 侧的结构性回归检查（不需要编译就能发现的一类错）。

由来：`ForayMigrationQualityRespVO` 里同名字段被写了两遍（一次脚本重复插入），
javac 报 `已在类中定义了变量 resolvedIssues`。这个错误本身无害，
但它让 **Lombok 注解处理整体中止**，于是 198 条「找不到符号 getXxx/isAllGroups」的
连锁错误铺满编译日志——真正的 1 行问题被埋在 197 行噪音里。

因此这里静态检查两类「会让某人浪费半小时」的东西：
1. 同一个类体里的重复字段名（尤其 VO/DO，极易在批量脚本里重复插入）；
2. 重复的 import（同样是脚本拼接的常见残渣）。
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN_JAVA = ROOT / "foray-server" / "src" / "main" / "java"

# 字段声明：可选注解行之后、以类型 + 名字 + ; 结尾的那些顶层字段
FIELD = re.compile(r"^\s{4}(?:private|protected|public)\s+[\w<>\[\],.\s?]+\s+(\w+)\s*;", re.MULTILINE)
IMPORT = re.compile(r"^import\s+(static\s+)?([\w.]+);", re.MULTILINE)


def java_files() -> list[Path]:
    files = sorted(MAIN_JAVA.rglob("*.java"))
    assert files, "没有找到任何 Java 源文件"
    return files


def test_no_duplicate_fields_in_same_class() -> None:
    problems: list[str] = []
    for path in java_files():
        text = path.read_text(encoding="utf-8")
        # 按「类体」粗切：只比较同一缩进层级（4 空格）下的字段名
        names = [m.group(1) for m in FIELD.finditer(text)]
        seen: dict[str, int] = {}
        for name in names:
            seen[name] = seen.get(name, 0) + 1
        dups = [n for n, c in seen.items() if c > 1]
        if dups:
            problems.append(f"{path.relative_to(ROOT)}: 重复字段 {dups}")
    assert not problems, "存在重复字段声明（会让 Lombok 停止处理并产生大量连锁错误）：\n" + "\n".join(problems)


def test_no_duplicate_imports() -> None:
    problems: list[str] = []
    for path in java_files():
        text = path.read_text(encoding="utf-8")
        imports = [m.group(2) for m in IMPORT.finditer(text)]
        dups = sorted({i for i in imports if imports.count(i) > 1})
        if dups:
            problems.append(f"{path.relative_to(ROOT)}: 重复 import {dups}")
    assert not problems, "存在重复 import：\n" + "\n".join(problems)


def test_vo_classes_have_lombok_data() -> None:
    """VO/DO 依赖 Lombok 生成读写方法；漏了 @Data 会在调用点报找不到符号。"""
    missing = []
    for path in java_files():
        name = path.name
        if not (name.endswith("RespVO.java") or name.endswith("ReqVO.java") or name.endswith("DO.java")):
            continue
        text = path.read_text(encoding="utf-8")
        if "@Data" not in text and "@Getter" not in text:
            missing.append(str(path.relative_to(ROOT)))
    assert not missing, f"这些 VO/DO 没有 @Data，调用方拿不到 getter/setter：{missing}"