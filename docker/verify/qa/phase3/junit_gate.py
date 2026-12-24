#!/usr/bin/env python3
"""Strict surefire JUnit gate for the fund IT/Guard suites.

Fails on: malformed XML, missing expected class report, duplicate class reports,
zero tests, non-zero skipped/failures/errors, or unexpected test counts.
"""
import argparse
import glob
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_EXPECTED = {
    "FundMysqlConcurrencyTest": 29,
    "FundItGuardTest": 4,
}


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
                     int(root.attrib.get("failures", 0)), int(root.attrib.get("errors", 0)))
        except ValueError as e:
            errors.append("索引错误：%s 计数属性非法（%s）" % (path, e))
            continue
        if name in found:
            dup.setdefault(name, [found[name][0]]).append(path)
            continue
        found[name] = entry
    for name, paths in dup.items():
        errors.append("索引错误：%s 存在重复报告：%s" % (name, ", ".join(paths)))
    for name, count in expected.items():
        if name not in found:
            errors.append("MISSING %s" % name)
            continue
        path, tests, skipped, failures, errors_count = found[name]
        print("%s: tests=%d skipped=%d failures=%d errors=%d report=%s" %
              (name, tests, skipped, failures, errors_count, path))
        if tests <= 0:
            errors.append("零执行：%s tests=%d" % (name, tests))
        if tests != count:
            errors.append("测试数不符：%s tests=%d expected=%d" % (name, tests, count))
        if skipped:
            errors.append("必测跳过：%s skipped=%d" % (name, skipped))
        if failures or errors_count:
            errors.append("测试失败：%s failures=%d errors=%d" % (name, failures, errors_count))
    return errors


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--reports", default=".", help="root directory to scan for **/TEST-*.xml")
    ap.add_argument("--expected", default="", help="optional name=count,name=count override")
    args = ap.parse_args(argv)
    expected = dict(DEFAULT_EXPECTED)
    if args.expected:
        expected = {}
        for pair in args.expected.split(","):
            k, v = pair.split("=", 1)
            expected[k.strip()] = int(v)
    errors = scan(args.reports, expected)
    if errors:
        for e in errors:
            print("FAIL " + e)
        print("FAIL 资金 IT/Guard 报告门禁未通过（%d 项）" % len(errors))
        return 1
    print("PASS 资金 IT/Guard 报告完整且 0 skipped")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
