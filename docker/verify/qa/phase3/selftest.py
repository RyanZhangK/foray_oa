#!/usr/bin/env python3
"""Failure-injection self-test for the phase3 gates.

Proves that index errors (missing/malformed/zero-execution), required skips and
incomplete six-viewport evidence all fail, while a complete evidence set passes.
Also exercises junit_gate.py and the browser gate self-test (needs `node`).
No product code, DB or network is touched.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile

# Keep the QA gate self-test from leaving __pycache__ in the working tree.
sys.dont_write_bytecode = True

HERE = os.path.dirname(os.path.abspath(__file__))
INDEX = os.path.join(HERE, "acceptance_index.py")
JUNIT = os.path.join(HERE, "junit_gate.py")
BROWSER = os.path.join(HERE, "browser", "phase3.mjs")
SIX = ["360", "390", "430", "768", "1366", "1920"]

# The index module creates its evidence directory at import; point it at a temp dir
# so importing the ITEMS table never writes into the repository/workspace.
_IMPORT_EVIDENCE = tempfile.mkdtemp(prefix="qa7-index-import-")
os.environ.setdefault("QA_PHASE3_EVIDENCE", _IMPORT_EVIDENCE)
sys.path.insert(0, HERE)
import acceptance_index as idx  # noqa: E402

PAGES = sorted({p for _, _, _, rules in idx.ITEMS for _, pages in rules if pages for p in pages} |
               {"overview", "procurement-list", "my-advances", "finance-returns", "fund-stats", "approvals",
                "notices", "members", "attendance-heatmap", "attendance-today", "requests", "attendance-day",
                "procurement-register", "payment-multi-payer"})


def write(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(obj if isinstance(obj, str) else json.dumps(obj, ensure_ascii=False))


def suite(groups):
    return {"results": [{"group": g, "name": "%s ok" % g, "ok": True} for g in groups],
            "summary": {"failed": 0, "skipped": 0}}


def browser_report():
    checks = []
    scenarios = {s: set() for s in ("matrix", "states", "finance-ui", "attendance-ui", "print", "a11y", "refresh")}
    for _, _, _, rules in idx.ITEMS:
        for sc, pages in rules:
            if pages is None:
                scenarios[sc].update(PAGES)
            else:
                scenarios[sc].update(pages)
    for page in sorted(scenarios["matrix"]):
        for vp in SIX:
            checks.append({"scenario": "matrix", "page": page, "vp": vp, "name": "m %s %s" % (page, vp), "ok": True})
    for sc, pages in scenarios.items():
        if sc == "matrix":
            continue
        for page in sorted(pages):
            checks.append({"scenario": sc, "page": page, "name": "%s %s" % (sc, page), "ok": True})
    return {"summary": {"total": len(checks), "failed": 0, "skipped": 0},
            "manifest": {"pages": PAGES, "viewports": SIX + ["1440"], "requiredMatrixViewports": SIX},
            "checks": checks}


def valid_evidence():
    fin_groups = sorted({g for _, _, fg, _ in idx.ITEMS for g in fg if g.startswith("G")})
    att_groups = sorted({g for _, _, fg, _ in idx.ITEMS for g in fg if g.startswith("A")})
    return {
        "finance/results_finance.json": suite(fin_groups),
        "attendance/results_attendance.json": suite(att_groups),
        "auth/results_auth.json": suite(["C1", "C2", "C3", "C4"]),
        "browser/report.json": browser_report(),
    }


def run_index(evidence, mutate=None, raw=None):
    tmp = tempfile.mkdtemp(prefix="qa7-index-selftest-")
    try:
        ev = valid_evidence()
        if mutate:
            mutate(ev)
        for rel, obj in ev.items():
            write(os.path.join(tmp, rel), obj)
        if raw:
            for rel, text in raw.items():
                write(os.path.join(tmp, rel), text)
        env = dict(os.environ, QA_PHASE3_EVIDENCE=tmp)
        p = subprocess.run([sys.executable, INDEX], env=env, capture_output=True, text=True)
        errors = []
        try:
            with open(os.path.join(tmp, "acceptance-index.json"), encoding="utf-8") as f:
                errors = json.load(f).get("errors", [])
        except Exception:
            pass
        return p.returncode, (p.stdout + p.stderr), errors
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def expect(name, cond, detail=""):
    print("%s %s%s" % ("PASS" if cond else "FAIL", name, (" — " + detail) if detail and not cond else ""))
    if not cond:
        raise AssertionError(name + (": " + detail if detail else ""))


def index_cases():
    rc, out, errs = run_index(None)
    expect("index complete evidence passes", rc == 0 and not errs, out)
    for rel in ("finance/results_finance.json", "attendance/results_attendance.json",
                "auth/results_auth.json", "browser/report.json"):
        rc, out, errs = run_index(None, mutate=lambda ev, r=rel: ev.pop(r))
        expect("index missing %s fails" % rel, rc != 0 and any("缺报告" in e for e in errs), out)
    rc, out, errs = run_index(None, raw={"finance/results_finance.json": "{not json"})
    expect("index malformed JSON fails", rc != 0 and any("索引错误" in e for e in errs), out)
    rc, out, errs = run_index(None, mutate=lambda ev: ev["finance/results_finance.json"].update({"results": [], "summary": {"failed": 0, "skipped": 0}}))
    expect("index zero execution fails", rc != 0 and any("零执行" in e for e in errs), out)
    rc, out, errs = run_index(None, mutate=lambda ev: ev["attendance/results_attendance.json"]["results"][0].update({"ok": False}))
    expect("index failed assertion fails", rc != 0, out)
    def req_skip(ev):
        ev["browser/report.json"]["checks"].append({"scenario": "states", "page": "overview", "name": "required skip", "ok": True, "skipped": True})
    rc, out, errs = run_index(None, mutate=req_skip)
    expect("index required browser skip fails", rc != 0 and any("必测跳过" in e for e in errs), out)
    def info_skip(ev):
        ev["browser/report.json"]["checks"].append({"scenario": "states", "page": "overview", "name": "note", "ok": True, "skipped": True, "informational": True})
    rc, out, errs = run_index(None, mutate=info_skip)
    expect("index informational note allowed", rc == 0 and not errs, out)
    def missing_vp(ev):
        ev["browser/report.json"]["checks"] = [c for c in ev["browser/report.json"]["checks"]
                                                 if not (c.get("scenario") == "matrix" and c.get("page") == "overview" and c.get("vp") == "360")]
    rc, out, errs = run_index(None, mutate=missing_vp)
    expect("index missing six-size viewport fails", rc != 0 and any("六尺寸证据缺失" in e and "overview/360" in e for e in errs), out)
    def no_manifest(ev):
        ev["browser/report.json"].pop("manifest")
    rc, out, errs = run_index(None, mutate=no_manifest)
    expect("index missing browser manifest fails", rc != 0 and any("manifest" in e for e in errs), out)
    def no_checks(ev):
        ev["browser/report.json"].update({"checks": [], "summary": {"total": 0, "failed": 0, "skipped": 0}})
    rc, out, errs = run_index(None, mutate=no_checks)
    expect("index zero browser checks fails", rc != 0 and any("零执行" in e for e in errs), out)


def junit_xml(dirname, name, tests, skipped=0, failures=0, errors=0):
    os.makedirs(dirname, exist_ok=True)
    with open(os.path.join(dirname, "TEST-%s.xml" % name), "w", encoding="utf-8") as f:
        f.write('<testsuite name="com.x.%s" tests="%d" skipped="%d" failures="%d" errors="%d"></testsuite>' %
                (name, tests, skipped, failures, errors))


def run_junit(mutate=None):
    tmp = tempfile.mkdtemp(prefix="qa7-junit-selftest-")
    try:
        base = os.path.join(tmp, "foray-server", "target", "surefire-reports")
        junit_xml(base, "FundMysqlConcurrencyTest", 29)
        junit_xml(base, "FundItGuardTest", 4)
        if mutate:
            mutate(tmp, base)
        p = subprocess.run([sys.executable, JUNIT, "--reports", tmp], capture_output=True, text=True)
        return p.returncode, p.stdout + p.stderr
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def junit_cases():
    rc, out = run_junit()
    expect("junit complete passes", rc == 0 and "PASS" in out, out)
    rc, out = run_junit(lambda t, b: os.remove(os.path.join(b, "TEST-FundMysqlConcurrencyTest.xml")))
    expect("junit missing expected class fails", rc != 0 and "MISSING" in out, out)
    rc, out = run_junit(lambda t, b: junit_xml(b, "FundItGuardTest", 4, skipped=1))
    expect("junit skipped test fails", rc != 0 and "必测跳过" in out, out)
    rc, out = run_junit(lambda t, b: junit_xml(b, "FundMysqlConcurrencyTest", 28))
    expect("junit wrong count fails", rc != 0 and "测试数不符" in out, out)
    rc, out = run_junit(lambda t, b: junit_xml(b, "FundItGuardTest", 4, errors=1))
    expect("junit error count fails", rc != 0, out)
    rc, out = run_junit(lambda t, b: shutil.rmtree(b))
    expect("junit zero reports fails", rc != 0 and "零报告" in out, out)
    def dup(t, b):
        other = os.path.join(t, "other", "target", "surefire-reports")
        junit_xml(other, "FundMysqlConcurrencyTest", 29)
    rc, out = run_junit(dup)
    expect("junit duplicate report fails", rc != 0 and "重复报告" in out, out)
    def malformed(t, b):
        with open(os.path.join(b, "TEST-FundItGuardTest.xml"), "w", encoding="utf-8") as f:
            f.write("<testsuite")
    rc, out = run_junit(malformed)
    expect("junit malformed xml fails", rc != 0 and "索引错误" in out, out)


def browser_cases():
    if not shutil.which("node"):
        print("SKIP browser gate self-test — node 不可用")
        return
    p = subprocess.run(["node", BROWSER, "--gate-self-test"], capture_output=True, text=True)
    expect("browser gate self-test", p.returncode == 0 and "PASS" in (p.stdout + p.stderr), p.stdout + p.stderr)


def main():
    for fn in (index_cases, junit_cases, browser_cases):
        fn()
    print("ALL GATE SELF-TESTS PASS")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError as e:
        print("FAIL " + str(e))
        raise SystemExit(1)
