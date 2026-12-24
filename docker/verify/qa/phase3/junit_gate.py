#!/usr/bin/env python3
"""Strict surefire JUnit gate for the fund IT/Guard suites.

The expected test-case list is derived from the SAME-COMMIT Java test sources
(the required classes are fixed, the methods come from the source). Counts are
never hard-coded, so a baseline suite (29 cases) and an integration suite that
adds cases (for example 37) both pass only when every source test case appears
in the report exactly once.

Fails on: malformed XML, missing/duplicate class reports, missing/duplicate
source files, zero tests, non-zero skipped/failures/errors, missing or
unexpected test cases, and test annotations whose case list cannot be derived
(ParameterizedTest/RepeatedTest/TestFactory/TestTemplate).
"""
import argparse
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

REQUIRED_CLASSES = ("FundMysqlConcurrencyTest", "FundItGuardTest")
TEST_ANNOTATIONS = ("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate")
UNSUPPORTED_ANNOTATIONS = ("ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate")


def strip_java_noise(text):
    """Drop comments and string/char literals in one lexer pass.

    A single pass matters: stripping line comments first would cut a string such
    as "jdbc:mysql://..." at its "//", leaving an unterminated quote that then
    swallows real code in a later string-matching pass.
    """
    token = re.compile(
        r'"(?:\\.|[^"\\])*"'
        r"|'(?:\\.|[^'\\])*'"
        r"|//[^\n]*"
        r"|/\*.*?\*/",
        re.S,
    )

    def repl(m):
        value = m.group(0)
        if value.startswith("/*"):
            return "\n" * value.count("\n")
        return " "

    return token.sub(repl, text)


# Annotation lines (one annotation per line, optional parentheses) directly
# above a method declaration. The method name group is the last identifier
# before "(".
METHOD_RE = re.compile(
    r"(?m)^[ \t]*"
    r"((?:@[A-Za-z_][\w.]*(?:\([^()\n]*\))?[ \t]*\r?\n\s*)*)"
    r"(?:(?:public|protected|private|static|final|abstract|synchronized|native|strictfp|default)[ \t]+)*"
    r"(?:(?:<[^>\n]+>)[ \t]+)?"
    r"(?:[A-Za-z_][\w.$<>\[\],?]*[ \t]+)+"
    r"([A-Za-z_]\w*)[ \t]*\([^;{}]*\)[ \t]*(?:throws[^{]+)?\{"
)


def parse_source(path):
    """Return (expected test method names, unsupported annotations, errors)."""
    with open(path, encoding="utf-8") as f:
        text = strip_java_noise(f.read())
    methods = []
    unsupported = []
    errors = []
    seen_annotations = 0
    for match in METHOD_RE.finditer(text):
        ann_text = match.group(1)
        name = match.group(2)
        anns = re.findall(r"@([A-Za-z_][\w.]*)", ann_text)
        for ann in anns:
            if ann in TEST_ANNOTATIONS:
                seen_annotations += 1
        if not any(ann in TEST_ANNOTATIONS for ann in anns):
            continue
        bad = [ann for ann in anns if ann in UNSUPPORTED_ANNOTATIONS]
        if bad:
            unsupported.append("%s (%s)" % (name, ", ".join(sorted(set(bad)))))
            continue
        methods.append(name)
    raw_test_count = len(re.findall(r"@(?:%s)\b" % "|".join(TEST_ANNOTATIONS), text))
    if raw_test_count != seen_annotations:
        errors.append("索引错误：%s 有 %d 个测试注解但只解析出 %d 个方法（格式不支持或源码异常）"
                      % (path, raw_test_count, seen_annotations))
    dups = sorted({m for m in methods if methods.count(m) > 1})
    if dups:
        errors.append("索引错误：%s 源码存在重名用例：%s" % (path, ", ".join(dups)))
    return methods, unsupported, errors


def find_source(source_root, class_name):
    candidates = []
    pattern = os.path.join(source_root, "**", class_name + ".java")
    for path in glob.glob(pattern, recursive=True):
        rel = os.path.relpath(path, source_root).split(os.sep)
        if any(part.startswith(".") for part in rel) or "target" in rel:
            continue
        if "src" in rel and "test" in rel and "java" in rel:
            candidates.append(path)
    return sorted(candidates)


def expected_from_source(source_root):
    expected = {}
    errors = []
    for class_name in REQUIRED_CLASSES:
        paths = find_source(source_root, class_name)
        if not paths:
            errors.append("缺少源码：%s 下未找到 src/test/java/**/%s.java" % (source_root, class_name))
            continue
        if len(paths) > 1:
            errors.append("索引错误：%s 源码不唯一：%s" % (class_name, ", ".join(paths)))
            continue
        methods, unsupported, source_errors = parse_source(paths[0])
        errors.extend(source_errors)
        if unsupported:
            errors.append("不支持的测试注解（无法从源码识别用例清单）：%s: %s"
                          % (class_name, ", ".join(unsupported)))
        if not methods:
            errors.append("零执行：%s 源码未发现可执行 @Test 用例（%s）" % (class_name, paths[0]))
        expected[class_name] = methods
    return expected, errors


def normalize_case_name(name):
    name = (name or "").strip()
    if name.endswith("()"):
        name = name[:-2]
    return name


def scan(reports, expected):
    errors = []
    found = {}
    dup = {}
    xml_files = sorted(glob.glob(os.path.join(reports, "**", "TEST-*.xml"), recursive=True))
    if not xml_files:
        errors.append("零报告：%s 下未找到 TEST-*.xml" % reports)
    for path in xml_files:
        try:
            root = ET.parse(path).getroot()
        except Exception as e:
            errors.append("索引错误：XML 无法解析 %s（%s）" % (path, e))
            continue
        raw_name = root.attrib.get("name", "")
        name = raw_name.split(".")[-1]
        if name not in expected:
            continue
        try:
            entry = (path, int(root.attrib.get("tests", 0)), int(root.attrib.get("skipped", 0)),
                     int(root.attrib.get("failures", 0)), int(root.attrib.get("errors", 0)),
                     [normalize_case_name(tc.attrib.get("name", "")) for tc in root.iter("testcase")])
        except ValueError as e:
            errors.append("索引错误：%s 计数属性非法（%s）" % (path, e))
            continue
        if name in found:
            dup.setdefault(name, [found[name][0]]).append(path)
            continue
        found[name] = entry
    for name, paths in dup.items():
        errors.append("索引错误：%s 存在重复报告：%s" % (name, ", ".join(paths)))
    for name in REQUIRED_CLASSES:
        count = len(expected.get(name, []))
        if count:
            print("SOURCE %s: expected=%d" % (name, count))
        if name not in expected or not expected[name]:
            continue
        if name not in found:
            errors.append("MISSING %s" % name)
            continue
        path, tests, skipped, failures, errors_count, cases = found[name]
        print("%s: tests=%d skipped=%d failures=%d errors=%d report=%s" %
              (name, tests, skipped, failures, errors_count, path))
        if tests <= 0:
            errors.append("零执行：%s tests=%d" % (name, tests))
        if tests != len(cases):
            errors.append("索引错误：%s tests=%d 但 XML 只有 %d 条 testcase 清单" % (name, tests, len(cases)))
        if tests != count:
            errors.append("测试数不符：%s tests=%d expected=%d" % (name, tests, count))
        if skipped:
            errors.append("必测跳过：%s skipped=%d" % (name, skipped))
        if failures or errors_count:
            errors.append("测试失败：%s failures=%d errors=%d" % (name, failures, errors_count))
        expected_set = set(expected[name])
        seen = set()
        case_dups = sorted({c for c in cases if c in seen or cases.count(c) > 1})
        for case in cases:
            seen.add(case)
        if case_dups:
            errors.append("索引错误：%s XML 存在重复用例：%s" % (name, ", ".join(case_dups)))
        missing = sorted(expected_set - seen)
        if missing:
            errors.append("缺少用例：%s 源码有但报告无：%s" % (name, ", ".join(missing)))
        unexpected = sorted(seen - expected_set)
        if unexpected:
            errors.append("多余用例：%s 报告有但源码无：%s" % (name, ", ".join(unexpected)))
    return errors


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--reports", default=".", help="root directory to scan for **/TEST-*.xml")
    ap.add_argument("--source-root", default=".", help="repo root containing src/test/java sources")
    args = ap.parse_args(argv)
    expected, source_errors = expected_from_source(args.source_root)
    errors = list(source_errors)
    errors.extend(scan(args.reports, expected))
    if errors:
        for e in errors:
            print("FAIL " + e)
        print("FAIL 资金 IT/Guard 报告门禁未通过（%d 项）" % len(errors))
        return 1
    summary = ", ".join("%s=%d" % (name, len(expected[name])) for name in REQUIRED_CLASSES)
    print("PASS 资金 IT/Guard 报告与源码用例清单一致且 0 skipped（%s）" % summary)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
