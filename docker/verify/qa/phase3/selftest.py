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


def recount(report):
    rows = report["results"]
    passed = sum(x["ok"] for x in rows)
    report.update(total=len(rows), passed=passed, failed=len(rows) - passed)
    return report


def suite(name, groups):
    return recount({"suite": name, "results": [{"group": g, "name": "%s ok" % g, "ok": True} for g in groups]})


def browser_report():
    checks = []
    scenarios = {s: set() for s in ("matrix", "states", "finance-ui", "attendance-ui", "print", "a11y", "refresh", "workbench", "workbench-actions")}
    for _, _, _, rules in idx.ITEMS:
        for sc, pages in rules:
            if pages is None:
                scenarios[sc].update(PAGES)
            else:
                scenarios[sc].update(pages)
    for name in ("OA32 own pending amount and count match API", "OA32 recent thirteen week heatmap matches API",
                 "OA32 month attendance summary matches API", "OA32 detail navigation preserves query advance",
                 "OA32 detail navigation preserves query day", "OA32 detail navigation preserves query month"):
        checks.append({"scenario": "workbench", "page": "overview", "name": name, "ok": True})
    for page in sorted(scenarios["matrix"]):
        for vp in SIX:
            checks.append({"scenario": "matrix", "page": page, "vp": vp, "name": "m %s %s" % (page, vp), "ok": True})
    for sc, pages in scenarios.items():
        if sc == "matrix":
            continue
        for page in sorted(pages):
            checks.append({"scenario": sc, "page": page, "name": "%s %s" % (sc, page), "ok": True})
    for action in ("repayment confirmation", "refund", "correction approval", "settlement recalculation"):
        checks.append({"scenario": "workbench-actions", "page": "overview", "name": "OA32 API-triggered %s: open overview automatically refetches and matches changed API" % action, "ok": True})
    return {"summary": {"total": len(checks), "failed": 0, "skipped": 0},
            "manifest": {"pages": PAGES, "viewports": SIX + ["1440"], "requiredMatrixViewports": SIX},
            "checks": checks}


def valid_evidence():
    fin_groups = sorted({g for _, _, fg, _ in idx.ITEMS for g in fg if g.startswith("G")})
    att_groups = sorted({g for _, _, fg, _ in idx.ITEMS for g in fg if g.startswith("A")})
    auth = suite("auth", [])
    for group, cases in idx.AUTH_REQUIRED.items():
        for name, expected in cases.items():
            detail = {"allow": "http=200 code=0", "deny": "http=200 code=403", "guard": "deleted=0"}[expected]
            auth["results"].append({"group": group, "name": name, "ok": True, "detail": detail})
    attendance = suite("attendance", [g for g in att_groups if g != "A15"])
    for name in ("A15 本人待归还摘要含金额与笔数", "A15 本人近13周热力图范围与天数正确", "A15 同一热力图响应含本月出勤摘要"):
        attendance["results"].append({"group": "A15", "name": name, "ok": True})
    return {
        "finance/results_finance.json": suite("finance", fin_groups),
        "attendance/results_attendance.json": recount(attendance),
        "auth/results_auth.json": recount(auth),
        "browser/report.json": browser_report(),
    }


def run_index(evidence, mutate=None, raw=None, entry=False):
    root = tempfile.mkdtemp(prefix="qa7-index-selftest-")
    tmp = os.path.join(root, "phase3")
    try:
        ev = evidence if evidence is not None else valid_evidence()
        if mutate:
            mutate(ev)
        for rel, obj in ev.items():
            write(os.path.join(tmp, rel), obj)
        if raw:
            for rel, text in raw.items():
                write(os.path.join(tmp, rel), text)
        env = dict(os.environ, QA_PHASE3_EVIDENCE=tmp, QA_EVIDENCE_DIR=tmp)
        cmd = [sys.executable, INDEX]
        if entry:
            # Exercise the unmodified phase3 entry and its PIPESTATUS propagation.
            # Stub the stack attestation and producers within this fake repo only.
            # The actual attestation is tested by verify/ci/selftest.py.
            scripts = os.path.join(root, "repo", "docker", "verify", "qa", "phase3")
            write(os.path.join(os.path.dirname(scripts), "attachment_env.sh"), "return 0\n")
            for name in ("prepare_fixture.py", "auth_cache_qa.py", "finance_api_qa.py",
                         "attendance_api_qa.py", "browser/seed_finance.py", "browser/run.sh"):
                write(os.path.join(scripts, name), "# use the isolated evidence above\n")
            shutil.copy(INDEX, scripts)
            cmd = ["bash", shutil.copy(os.path.join(HERE, "run.sh"), scripts)]
        p = subprocess.run(cmd, env=env, capture_output=True, text=True)
        errors = []
        try:
            with open(os.path.join(tmp, "acceptance-index.json"), encoding="utf-8") as f:
                errors = json.load(f).get("errors", [])
        except Exception:
            pass
        return p.returncode, (p.stdout + p.stderr), errors
    finally:
        shutil.rmtree(root, ignore_errors=True)


def expect(name, cond, detail=""):
    print("%s %s%s" % ("PASS" if cond else "FAIL", name, (" — " + detail) if detail and not cond else ""))
    if not cond:
        raise AssertionError(name + (": " + detail if detail else ""))


def api_gate_cases():
    def rejects(label, ev, reason):
        for entry in (False, True):
            rc, out, errors = run_index(ev, entry=entry)
            propagated = not entry or "auth=0 finance=0 attendance=0 browser_seed=0 browser=0 index=1" in out
            expect("%s rejects %s" % ("phase3 entry" if entry else "index", label),
                   rc == 1 and propagated and any(reason in e for e in errors), out + str(errors))

    auth = "auth/results_auth.json"
    rc, out, errs = run_index(None, entry=True)
    expect("phase3 entry complete evidence passes", rc == 0 and "index=0" in out and not errs, out)
    for key, value in (("total", 0), ("passed", -1), ("failed", 1), ("failed", False)):
        ev = valid_evidence()
        ev[auth][key] = value
        rejects("auth.%s=%r" % (key, value), ev, "auth." + key)
    ev = valid_evidence()
    ev[auth].pop("passed")
    rejects("missing API count", ev, "auth.passed")
    ev = valid_evidence()
    ev[auth] = None
    rejects("null auth report", ev, "结果结构非法")
    for suite, group in (("attendance", "A7"), ("finance", "X")):
        ev = valid_evidence()
        report = ev["%s/results_%s.json" % (suite, suite)]
        report["results"].append({"group": group, "name": "unmapped", "ok": False})
        recount(report)  # totals agree, failure must still block independently of OA mapping
        rejects("failed " + group, ev, "API 断言失败：" + suite)
    for group in ("C1", "C2", "C3", "C4"):
        ev = valid_evidence()
        report = ev[auth]
        report["results"] = [x for x in report["results"] if x["group"] != group]
        recount(report)
        rejects("missing " + group, ev, "授权必测证据缺失或重复：" + group)
        ev = valid_evidence()
        rows = [x for x in ev[auth]["results"] if x["group"] == group]
        rows[-1]["ok"] = False
        recount(ev[auth])
        rejects("failed " + group, ev, "API 断言失败：auth " + group)
        for row in rows:
            row.update(ok=True, skipped=True, informational=True)
        recount(ev[auth])
        rejects("no execution in " + group, ev, "授权必测证据缺失或重复：" + group)
        ev = valid_evidence()
        target = next(x for x in ev[auth]["results"] if x["group"] == group and
                      ("403" in x["name"] if group != "C3" else "第2轮" in x["name"]))
        target.update(skipped=True, informational=True)
        rejects("informational skip replacing " + target["name"], ev, "授权必测证据缺失或重复：" + group)
        target.pop("skipped")
        target.pop("informational")
        target["detail"] = "http=200 code=403" if group == "C3" else "http=200 code=0"
        rejects("wrong response for " + group, ev, "授权响应与预期不符：" + group)


def index_cases():
    api_gate_cases()
    rc, out, errs = run_index(None)
    expect("index complete evidence passes", rc == 0 and not errs, out)
    def missing_a15(ev):
        ev["attendance/results_attendance.json"]["results"] = [
            x for x in ev["attendance/results_attendance.json"]["results"] if x.get("group") != "A15"
        ]
        recount(ev["attendance/results_attendance.json"])
    rc, out, errs = run_index(None, mutate=missing_a15)
    expect("index missing OA-32 A15 workbench group fails", rc != 0 and "FAIL" in out and not errs, out)
    def partial_a15(ev):
        report = ev["attendance/results_attendance.json"]
        report["results"].pop()
        recount(report)
    rc, out, errs = run_index(None, mutate=partial_a15)
    expect("index partial OA-32 A15 projections fail", rc != 0 and not errs, out)
    def skipped_day_link(ev):
        check = next(x for x in ev["browser/report.json"]["checks"] if x["name"] == "OA32 detail navigation preserves query day")
        check.update(skipped=True, informational=True)
    rc, out, errs = run_index(None, mutate=skipped_day_link)
    expect("index informational skip cannot replace OA-32 day detail", rc != 0, out)
    def missing_workbench(ev):
        ev["browser/report.json"]["checks"] = [
            x for x in ev["browser/report.json"]["checks"] if x.get("scenario") != "workbench"
        ]
    rc, out, errs = run_index(None, mutate=missing_workbench)
    expect("index missing OA-32 browser workbench fails", rc != 0, out)
    for action in ("repayment confirmation", "refund", "correction approval", "settlement recalculation"):
        def missing_action(ev, action=action):
            ev["browser/report.json"]["checks"] = [x for x in ev["browser/report.json"]["checks"] if not x.get("name", "").startswith("OA32 API-triggered " + action + ":")]
        rc, out, errs = run_index(None, mutate=missing_action)
        expect("index missing real workbench action fails: " + action, rc != 0, out)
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


JUNIT_BASE = ["base_%02d" % i for i in range(29)]
JUNIT_NEW = ["aud09_14_%02d" % i for i in range(8)]
JUNIT_GUARD = ["guard_%02d" % i for i in range(4)]


def junit_source(root, methods_a, guard=JUNIT_GUARD, extra=""):
    """Write a synthetic src/test/java tree with real @Test-shaped methods."""
    def body(methods, extra_text=""):
        lines = []
        for m in methods:
            lines.append("    @Test")
            lines.append("    void %s() {" % m)
            lines.append('        // fake @Test in comment must be ignored')
            lines.append('        String url = "jdbc:mysql://host/db"; String fake = "@Test x";')
            lines.append("    }")
        lines.append(extra_text)
        return "\n".join(lines)
    base = os.path.join(root, "src", "test", "java", "com", "x")
    os.makedirs(base, exist_ok=True)
    with open(os.path.join(base, "FundMysqlConcurrencyTest.java"), "w", encoding="utf-8") as f:
        f.write("package com.x;\nclass FundMysqlConcurrencyTest {\n%s\n}\n" % body(methods_a, extra))
    with open(os.path.join(base, "FundItGuardTest.java"), "w", encoding="utf-8") as f:
        f.write("package com.x;\nclass FundItGuardTest {\n%s\n}\n" % body(guard))


def junit_xml(dirname, name, methods, tests=None, skipped=0, failures=0, errors=0):
    os.makedirs(dirname, exist_ok=True)
    if tests is None:
        tests = len(methods)
    cases = "".join('<testcase name="%s" classname="com.x.%s"/>' % (m, name) for m in methods)
    with open(os.path.join(dirname, "TEST-%s.xml" % name), "w", encoding="utf-8") as f:
        f.write('<testsuite name="com.x.%s" tests="%d" skipped="%d" failures="%d" errors="%d">%s</testsuite>' %
                (name, tests, skipped, failures, errors, cases))


def run_junit(mutate=None, integration=False, source_a=None, report_a=None, extra_source=""):
    tmp = tempfile.mkdtemp(prefix="qa7-junit-selftest-")
    try:
        if source_a is None:
            source_a = JUNIT_BASE + (JUNIT_NEW if integration else [])
        if report_a is None:
            report_a = source_a
        junit_source(tmp, source_a, extra=extra_source)
        base = os.path.join(tmp, "foray-server", "target", "surefire-reports")
        junit_xml(base, "FundMysqlConcurrencyTest", report_a)
        junit_xml(base, "FundItGuardTest", JUNIT_GUARD)
        if mutate:
            mutate(tmp, base)
        p = subprocess.run([sys.executable, JUNIT, "--reports", tmp, "--source-root", tmp],
                           capture_output=True, text=True)
        return p.returncode, p.stdout + p.stderr
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def junit_cases():
    rc, out = run_junit()
    expect("junit baseline 29 matches source passes", rc == 0 and "PASS" in out, out)
    rc, out = run_junit(integration=True)
    expect("junit integration 37 matches source passes", rc == 0 and "PASS" in out, out)
    rc, out = run_junit(integration=True, report_a=JUNIT_BASE)
    expect("junit integration source 37 vs report 29 fails with all 8 new missing",
           rc != 0 and "缺少用例" in out and "测试数不符" in out and
           all(m in out for m in JUNIT_NEW), out)
    rc, out = run_junit(report_a=JUNIT_BASE + JUNIT_NEW)
    expect("junit baseline source 29 rejects unexpected 37 report",
           rc != 0 and "多余用例" in out and all(m in out for m in JUNIT_NEW), out)
    def one_missing_dup(t, b):
        junit_xml(b, "FundMysqlConcurrencyTest", JUNIT_BASE[:-1] + [JUNIT_BASE[0]])
    rc, out = run_junit(one_missing_dup)
    expect("junit one source case missing (duplicate fills count) fails",
           rc != 0 and "缺少用例" in out and "重复用例" in out and JUNIT_BASE[-1] in out, out)
    def count_only(t, b):
        junit_xml(b, "FundMysqlConcurrencyTest", [], tests=29)
    rc, out = run_junit(count_only)
    expect("junit count-only report without testcase names fails",
           rc != 0 and "索引错误" in out and "testcase" in out, out)
    rc, out = run_junit(lambda t, b: os.remove(os.path.join(b, "TEST-FundMysqlConcurrencyTest.xml")))
    expect("junit missing expected class fails", rc != 0 and "MISSING" in out, out)
    rc, out = run_junit(lambda t, b: junit_xml(b, "FundItGuardTest", JUNIT_GUARD, skipped=1))
    expect("junit skipped test fails", rc != 0 and "必测跳过" in out, out)
    rc, out = run_junit(mutate=lambda t, b: junit_xml(b, "FundItGuardTest", JUNIT_GUARD[:-1]),
                        report_a=JUNIT_BASE)
    expect("junit wrong guard list fails", rc != 0 and "缺少用例" in out, out)
    rc, out = run_junit(lambda t, b: junit_xml(b, "FundItGuardTest", JUNIT_GUARD, errors=1))
    expect("junit error count fails", rc != 0, out)
    rc, out = run_junit(lambda t, b: shutil.rmtree(b))
    expect("junit zero reports fails", rc != 0 and "零报告" in out, out)
    def dup(t, b):
        other = os.path.join(t, "other", "target", "surefire-reports")
        junit_xml(other, "FundMysqlConcurrencyTest", JUNIT_BASE)
    rc, out = run_junit(dup)
    expect("junit duplicate report fails", rc != 0 and "重复报告" in out, out)
    def malformed(t, b):
        with open(os.path.join(b, "TEST-FundItGuardTest.xml"), "w", encoding="utf-8") as f:
            f.write("<testsuite")
    rc, out = run_junit(malformed)
    expect("junit malformed xml fails", rc != 0 and "索引错误" in out, out)
    def missing_source(t, b):
        os.remove(os.path.join(t, "src", "test", "java", "com", "x", "FundItGuardTest.java"))
    rc, out = run_junit(missing_source)
    expect("junit missing source fails", rc != 0 and "缺少源码" in out, out)
    rc, out = run_junit(extra_source="    @ParameterizedTest\n    void param(String x) {\n    }")
    expect("junit parameterized annotation cannot be indexed fails", rc != 0 and "不支持的测试注解" in out, out)
    def zero_source(t, b):
        with open(os.path.join(t, "src", "test", "java", "com", "x", "FundItGuardTest.java"), "w",
                  encoding="utf-8") as f:
            f.write("package com.x;\nclass FundItGuardTest {\n}\n")
    rc, out = run_junit(zero_source)
    expect("junit zero source tests fails", rc != 0 and "零执行" in out, out)


def redis_compose_cases():
    """The compose fallback runs inside POSIX sh (Alpine ash in CI); prove argv survives."""
    tmp = tempfile.mkdtemp(prefix="qa7-redis-compose-")
    old = dict(os.environ)
    try:
        bindir = os.path.join(tmp, "bin")
        os.makedirs(bindir)
        with open(os.path.join(bindir, "docker"), "w", encoding="utf-8") as f:
            f.write('#!/bin/sh\n'
                    'while [ "$#" -gt 0 ] && [ "$1" != "exec" ]; do shift; done\n'
                    '[ "$#" -gt 0 ] || { echo "docker stub: missing exec" >&2; exit 64; }\n'
                    'shift\n'
                    'while [ "$#" -gt 0 ]; do\n'
                    '  case "$1" in -T) shift ;; -e) shift 2 ;; *) break ;; esac\n'
                    'done\n'
                    'shift\n'
                    'exec "$@"\n')
        with open(os.path.join(bindir, "redis-cli"), "w", encoding="utf-8") as f:
            f.write('#!/bin/sh\n'
                    'printf "ARGV"\n'
                    'for a in "$@"; do printf "|%s" "$a"; done\n'
                    'printf "\\n"\n'
                    'if [ -n "${REDISCLI_AUTH:-}" ]; then echo "AUTH=set"; else echo "AUTH=unset"; fi\n')
        for name in ("docker", "redis-cli"):
            os.chmod(os.path.join(bindir, name), 0o755)
        os.environ["PATH"] = bindir + os.pathsep + old.get("PATH", "")
        for key in ("QA_REDIS_HOST", "QA_REDIS_PORT", "QA_REDIS_PASSWORD", "COMPOSE_PROJECT_NAME"):
            os.environ.pop(key, None)
        os.environ["PROJECT"] = "foray-qa-selftest"
        os.environ["ENV_FILE"] = os.path.join(tmp, ".env.qa")
        os.environ["QA_REDIS_DB"] = "2"
        os.environ["FORAY_REDIS_PASSWORD"] = "compose-secret"
        import qa_api
        from unittest.mock import patch
        with patch.object(qa_api, 'require_qa_targets') as attested:
            out = qa_api.redis_run("--scan", "--pattern", "*menu_role_ids*")
            attested.assert_called_once_with()
        lines = out.splitlines()
        expect("redis compose passes client argv unchanged through POSIX sh",
               len(lines) == 2 and lines[0] == "ARGV|--no-auth-warning|--raw|-n|2|--scan|--pattern|*menu_role_ids*", out)
        expect("redis compose passes auth via env only (not argv)", lines[-1] == "AUTH=set", out)
        expect("redis compose does not expose password in output", "compose-secret" not in out, out)
    finally:
        os.environ.clear()
        os.environ.update(old)
        shutil.rmtree(tmp, ignore_errors=True)


def cache_key_cases():
    """Targeted eviction matches tenant/prefix key shapes but never unrelated keys."""
    import qa_api
    ids = {"3040", "9151"}
    matched = [
        ("menu_role_ids", "menu_role_ids:3040"),
        ("menu_role_ids", "menu_role_ids:1:3040"),
        ("menu_role_ids", "menu_role_ids::3040"),
        ("menu_role_ids", "menu_role_ids:3040:1"),
        ("role", "role:9151"),
        ("role", "role:1:9151"),
        ("role", "prefix:role:9151"),
    ]
    for family, key in matched:
        expect("cache key matched %s" % key, qa_api._cache_key_matches(key, family, ids), key)
    rejected = [
        ("menu_role_ids", "menu_role_ids:3041"),
        ("menu_role_ids", "menu_role_ids:1:3041"),
        ("role", "role:9999"),
        ("menu_role_ids", "other:3040"),
        ("menu_role_ids", "menu_role_ids:abc:3040"),
        ("role", "menu_role_ids:3040"),
    ]
    for family, key in rejected:
        expect("cache key rejected %s for %s" % (key, family), not qa_api._cache_key_matches(key, family, ids), key)


def evidence_path_cases():
    """Suite summaries must land where acceptance_index/README expect them."""
    import qa_api
    qa_api.EVIDENCE = tempfile.mkdtemp(prefix="qa7-results-")
    for name in ("finance", "attendance", "auth"):
        r = qa_api.Results(name)
        r.check("pass", True)
        expect("Results(%s) writes no failures" % name, r.summary() == 0, name)
        p = os.path.join(qa_api.EVIDENCE, name, "results_%s.json" % name)
        expect("Results(%s) writes suite subdir report" % name, os.path.isfile(p), p)


def browser_cases():
    if not shutil.which("node"):
        print("SKIP browser gate self-test — node 不可用")
        return
    p = subprocess.run(["node", BROWSER, "--gate-self-test"], capture_output=True, text=True)
    expect("browser gate self-test", p.returncode == 0 and "PASS" in (p.stdout + p.stderr), p.stdout + p.stderr)


def main():
    for fn in (index_cases, junit_cases, redis_compose_cases, cache_key_cases, evidence_path_cases, browser_cases):
        fn()
    print("ALL GATE SELF-TESTS PASS")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError as e:
        print("FAIL " + str(e))
        raise SystemExit(1)
