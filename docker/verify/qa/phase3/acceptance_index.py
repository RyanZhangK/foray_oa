#!/usr/bin/env python3
"""Aggregate phase3 QA evidence into acceptance-index.json + report.md (A4 §7.2).

Never upgrades missing evidence to pass: missing result group / browser report =>
verdict not_run with reason. Inputs are produced by the sibling QA scripts.
"""
import json
import os
from datetime import datetime

E = os.environ.get("QA_PHASE3_EVIDENCE") or os.path.join(os.environ.get("QA_EVIDENCE_DIR") or os.environ.get("EVIDENCE_DIR") or ".", "phase3")
E = os.path.abspath(E)
os.makedirs(E, exist_ok=True)
SHA = os.environ.get("GITHUB_SHA") or os.environ.get("QA_GIT_SHA") or "local"
RUN_ID = os.environ.get("GITHUB_RUN_ID") or os.environ.get("QA_RUN_ID") or "local"
ATTEMPT = os.environ.get("GITHUB_RUN_ATTEMPT") or "1"
SEED = os.environ.get("PHASE3_SEED_VERSION") or "qa7-seed-v1"

ITEMS = [
    ("OA-25", "实际采购登记录实际支付/多人多笔/分摊=本次实付，审批金额不替代", ["G1", "G6", "G10"],
     [("finance-ui", ["procurement-register", "payment-multi-payer"])]),
    ("OA-26", "我的垫付聚合/筛选/分页/下钻/导出与个人余额", ["G2", "G3", "G4", "G8", "G9"],
     [("matrix", ["my-advances"]), ("finance-ui", ["my-advances"])]),
    ("OA-27", "归还登记/待确认冻结/本人确认/异议/幂等并发", ["G3", "G5", "G6", "G9"],
     [("finance-ui", ["finance-returns"])]),
    ("OA-28", "资金统计/筛选项/趋势/账龄/导出与服务端聚合", ["G7"],
     [("finance-ui", ["fund-stats"])]),
    ("OA-29", "退款关联来源/冲销更正/离队保留/应退不抵他人/审计", ["G4", "G8", "G9"],
     [("matrix", ["my-advances", "finance-returns"])]),
    ("OA-30", "热力图五档与边界、周排布、范围/主题/异常标记/失败状态", ["A1", "A2", "A3", "A4", "A5", "A6", "A8", "A10"],
     [("matrix", ["attendance-heatmap"]), ("attendance-ui", ["attendance-heatmap", "attendance-today", "requests"])]),
    ("OA-31", "出勤汇总/连续/达标周/日详情时间线与权限范围", ["A9", "A11", "A12", "A16"],
     [("attendance-ui", ["attendance-day", "attendance-heatmap"])]),
    ("OA-32", "工作台三块数据正确/直链/动作后同步刷新", ["A15"],
     [("matrix", ["overview"]), ("refresh", ["overview"])]),
    ("OA-21", "16 页统一模板/筛选/表格/分页/详情分组/按权限动作", [],
     [("matrix", None)]),
    ("OA-17", "统一业务术语/加载-空-失败可重试/不假成功", [],
     [("states", None), ("matrix", ["overview", "procurement-list", "my-advances", "finance-returns", "fund-stats", "approvals", "notices", "members", "attendance-heatmap"])]),
    ("OA-16", "AppShell/Overview 断点统一与 7 视口/1280 回归/44px 触控", [],
     [("matrix", None), ("a11y", None)]),
    ("OA-20", "亮/暗/跟随系统持久化、打印样式、键盘/焦点/读屏/对比度", [],
     [("matrix", None), ("a11y", None), ("print", None)]),
]


def load(rel):
    p = os.path.join(E, rel)
    try:
        with open(p, "r", encoding="utf-8") as f:
            return json.load(f), p
    except Exception:
        return None, p


def main():
    fin, fin_path = load("finance/results_finance.json")
    att, att_path = load("attendance/results_attendance.json")
    br, br_path = load("browser/report.json")
    fin_items = (fin or {}).get("results") or []
    att_items = (att or {}).get("results") or []
    br_checks = (br or {}).get("checks") or []
    br_failed = sum(1 for c in br_checks if not c.get("ok") and not c.get("skipped"))
    br_skipped = sum(1 for c in br_checks if c.get("skipped"))

    def suite_checks(items, groups, suite, path, command):
        out = []
        for g in groups:
            sel = [x for x in items if str(x.get("group")) == g]
            if not sel:
                out.append({"name": "%s %s" % (suite, g), "status": "not_run", "evidence": [os.path.relpath(path, E)],
                            "command": command, "detail": "结果组缺失（脚本未覆盖或未运行）"})
            else:
                bad = [x for x in sel if not x.get("ok")]
                out.append({"name": "%s %s (%d 断言)" % (suite, g, len(sel)),
                            "status": "failed" if bad else "passed",
                            "evidence": [os.path.relpath(path, E)], "command": command,
                            "detail": ("; ".join(x.get("name", "") for x in bad[:3]))[:400]})
        return out

    def browser_checks(rules):
        out = []
        for scenario, pages in rules:
            sel = [c for c in br_checks if c.get("scenario") == scenario and (pages is None or c.get("page") in pages)]
            if not sel:
                out.append({"name": "browser %s %s" % (scenario, ",".join(pages or ["all"])), "status": "not_run",
                            "evidence": ["browser/report.json"], "command": "node docker/verify/qa/phase3/browser/phase3.mjs", "detail": "浏览器断言缺失"})
                continue
            bad = [c for c in sel if not c.get("ok") and not c.get("skipped")]
            out.append({"name": "browser %s %s (%d 断言)" % (scenario, ",".join(pages or ["all"]), len(sel)),
                        "status": "failed" if bad else "passed",
                        "evidence": ["browser/report.json", "browser/report.md"], "command": "node docker/verify/qa/phase3/browser/phase3.mjs",
                        "detail": ("; ".join(c.get("name", "") for c in bad[:3]))[:400]})
        return out

    items = []
    n_pass = n_fail = n_not = 0
    for oid, desc, fgroups, brules in ITEMS:
        checks = suite_checks(fin_items, [g for g in fgroups if g.startswith("G")], "finance", fin_path,
                              "python3 docker/verify/qa/phase3/finance_api_qa.py")
        checks += suite_checks(att_items, [g for g in fgroups if g.startswith("A")], "attendance", att_path,
                               "python3 docker/verify/qa/phase3/attendance_api_qa.py")
        checks += browser_checks(brules)
        if any(c["status"] == "failed" for c in checks):
            verdict = "fail"; n_fail += 1
        elif any(c["status"] == "not_run" for c in checks) or not checks:
            verdict = "not_run"; n_not += 1
        else:
            verdict = "pass"; n_pass += 1
        items.append({
            "id": oid, "acceptance": desc, "checks": checks, "verdict": verdict,
            "notes": "evidence under artifacts/qa/phase3/ (hosted) or local QA run; sha=%s" % SHA,
        })
    out = {
        "schema": "phase3-acceptance-index/1.0",
        "sha": SHA, "run_id": RUN_ID, "attempt": ATTEMPT,
        "generated_at": datetime.utcnow().isoformat() + "Z", "seed_version": SEED,
        "mode": "hosted" if os.environ.get("GITHUB_ACTIONS") == "true" else "local",
        "items": items, "summary": {"passed": n_pass, "failed": n_fail, "not_run": n_not},
        "browser": {"reportPresent": bool(br), "total": len(br_checks), "failed": br_failed, "skipped": br_skipped},
        "sources": {"finance": bool(fin), "attendance": bool(att), "browser": bool(br)},
    }
    with open(os.path.join(E, "acceptance-index.json"), "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    lines = ["# Phase3 验收索引（%s）" % out["generated_at"], "",
             "- SHA：%s；run_id：%s；attempt：%s；mode：%s" % (SHA, RUN_ID, ATTEMPT, out["mode"]),
             "- 汇总：pass %d / fail %d / not_run %d" % (n_pass, n_fail, n_not),
             "- browser：report=%s，total=%d，failed=%d，skipped=%d" % (bool(br), len(br_checks), br_failed, br_skipped), ""]
    for it in items:
        lines.append("## %s — %s" % (it["id"], it["verdict"]))
        lines.append(it["acceptance"])
        for c in it["checks"]:
            lines.append("- [%s] %s；evidence=%s%s" % (c["status"], c["name"], ",".join(c["evidence"]), ("；" + c["detail"]) if c.get("detail") else ""))
        lines.append("")
    with open(os.path.join(E, "report.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("acceptance-index: pass=%d fail=%d not_run=%d -> %s" % (n_pass, n_fail, n_not, os.path.join(E, "acceptance-index.json")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
