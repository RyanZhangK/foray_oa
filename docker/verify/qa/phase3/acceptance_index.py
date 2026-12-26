#!/usr/bin/env python3
"""Aggregate phase3 QA evidence into acceptance-index.json + report.md (A4 §7.2).

Strict gate: never upgrades missing evidence to pass.  A missing/corrupt report,
zero executed assertions, a required (non-informational) skip, an index error,
or incomplete six-viewport matrix evidence all yield a failed verdict and a
non-zero exit code.  Only `informational` skipped entries are exempt.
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
SIX_VIEWPORTS = ["360", "390", "430", "768", "1366", "1920"]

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
     [("matrix", ["overview"]), ("refresh", ["overview"]),
      ("workbench", ["overview"]), ("workbench-actions", ["overview"])]),
    ("OA-21", "16 页统一模板/筛选/表格/分页/详情分组/按权限动作", [],
     [("matrix", None)]),
    ("OA-17", "统一业务术语/加载-空-失败可重试/不假成功", [],
     [("states", None), ("matrix", ["overview", "procurement-list", "my-advances", "finance-returns", "fund-stats", "approvals", "notices", "members", "attendance-heatmap"])]),
    ("OA-16", "AppShell/Overview 断点统一与 7 视口/1280 回归/44px 触控", [],
     [("matrix", None), ("a11y", None)]),
    ("OA-20", "亮/暗/跟随系统持久化、打印样式、键盘/焦点/读屏/对比度", [],
     [("matrix", None), ("a11y", None), ("print", None)]),
]


def load_json(rel):
    p = os.path.join(E, rel)
    try:
        with open(p, "r", encoding="utf-8") as f:
            return json.load(f), p, None
    except FileNotFoundError:
        return None, p, "缺报告：%s 不存在" % rel
    except Exception as e:  # malformed JSON / unreadable
        return None, p, "索引错误：%s 无法解析（%s）" % (rel, e)


# auth_cache_qa.py publishes assertion names, not stable case IDs. Match both
# group and name so a repeated allow cannot stand in for a missing denial.
AUTH_REQUIRED = {
    "C1": {
        "C1 精确失效 QA 权限缓存（未全局清空，哨兵保留）": "guard",
        "C1 冷缓存 qa9101 热力图 200": "allow",
        "C1 冷缓存 qa9101 采购分页 200": "allow",
        "C1 反例 qa9113 热力图 403": "deny",
        "C1 反例 qa9113 采购分页 403": "deny",
        "C1 普通成员 qa9102 采购分页 200（角色 25704 自带 query 权限）": "allow",
    },
    "C2": {
        "C2 预热：9112 查看 9107 热力图 200（填充 3043 角色缓存）": "allow",
        "C2 热缓存因果：DB 撤销 3043 但不失效缓存仍 200（旧授权滞留）": "allow",
        "C2 精确失效后缺 3043 授权：9112 查看 9107 热力图 403（未放宽团队查看）": "deny",
        "C2 fixture 精确失效后 9112 查看 9107 热力图 200": "allow",
        "C2 fixture 精确失效后 qa9101 热力图 200": "allow",
        "C2 fixture 精确失效后 qa9101 采购分页 200（25704 自带 query 权限）": "allow",
    },
    "C3": {
        "C3 第1轮预热调用 qa9101 热力图 200": "allow",
        "C3 第1轮再跑 fixture 后采购分页 200": "allow",
        "C3 第2轮预热调用 qa9101 热力图 200": "allow",
        "C3 第2轮再跑 fixture 后采购分页 200": "allow",
        "C3 连续 fixture 后热力图 200": "allow",
    },
    "C4": {
        "C4 连续运行后 qa9113 热力图仍 403": "deny",
        "C4 连续运行后 qa9102 采购分页仍 200（角色 25704 合法）": "allow",
        "C4 普通成员 qa9102 热力图 200（未放宽到无权用户）": "allow",
        "C4 本人成员 qa9102 可读本人假勤申请（3011）": "allow",
        "C4 无权限 qa9113 假勤申请仍 403": "deny",
    },
}


def validate_auth(executed, errors):
    for group, cases in AUTH_REQUIRED.items():
        for name, expected in cases.items():
            rows = [x for x in executed if x["group"] == group and x["name"] == name and x["ok"]]
            if len(rows) != 1:
                errors.append("授权必测证据缺失或重复：%s/%s（通过 %d 次）" % (group, name, len(rows)))
                continue
            # See Results.expect_forbidden: either transport or business code 403.
            fields = str(rows[0].get("detail", "")).split()[:2]
            if ((expected == "allow" and fields != ["http=200", "code=0"]) or
                    (expected == "deny" and "http=403" not in fields and "code=403" not in fields)):
                errors.append("授权响应与预期不符：%s/%s" % (group, name))


def validate_suite(data, suite, errors):
    """Cross-check qa_api.Results.summary and return executed assertions only."""
    if not isinstance(data, dict) or not isinstance(data.get("results"), list):
        errors.append("索引错误：%s 结果结构非法（缺少 results 列表）" % suite)
        return []
    if data.get("suite") != suite:
        errors.append("索引错误：%s suite 不匹配" % suite)
    items = data["results"]
    passed = 0
    executed = []
    for i, x in enumerate(items):
        if (not isinstance(x, dict) or not isinstance(x.get("ok"), bool)
                or not all(isinstance(x.get(k), str) and x[k].strip() for k in ("name", "group"))
                or not all(isinstance(x.get(k, False), bool) for k in ("skipped", "informational"))):
            errors.append("索引错误：%s results[%d] 结构非法" % (suite, i))
            continue
        if x["ok"]:
            passed += 1
        else:
            errors.append("API 断言失败：%s %s/%s" % (suite, x["group"], x["name"]))
        if x.get("skipped"):
            if not x.get("informational"):
                errors.append("必测跳过：%s %s/%s" % (suite, x["group"], x["name"]))
            continue
        executed.append(x)
    if not executed:
        errors.append("零执行：%s 未产生任何执行断言" % suite)
    counts = {"total": len(items), "passed": passed, "failed": len(items) - passed}
    for key, actual in counts.items():
        if type(data.get(key)) is not int or data[key] != actual:
            errors.append("索引错误：%s.%s=%r 与逐条结果 %d 不符" % (suite, key, data.get(key), actual))
    if suite == "auth":
        validate_auth(executed, errors)
    if isinstance(data.get("summary"), dict):
        summary = data["summary"]
        if summary.get("failed", 0) or summary.get("skipped", 0):
            errors.append("索引错误：%s summary 含 failed=%s skipped=%s" % (suite, summary.get("failed"), summary.get("skipped")))
    return executed


def validate_browser(br, errors):
    """Validate browser report: shape, zero execution, required skips, six-size evidence."""
    if not isinstance(br, dict) or not isinstance(br.get("checks"), list):
        errors.append("索引错误：browser/report.json 结构非法（缺少 checks 列表）")
        return []
    checks = br["checks"]
    info_skips = 0
    for i, c in enumerate(checks):
        if not isinstance(c, dict) or not isinstance(c.get("ok"), bool) or "name" not in c:
            errors.append("索引错误：browser checks[%d] 结构非法" % i)
            continue
        if c.get("skipped"):
            if c.get("informational"):
                info_skips += 1
            else:
                errors.append("必测跳过：browser %s/%s" % (c.get("scenario"), c.get("name")))
        elif c.get("ok") is False:
            errors.append("浏览器断言失败：%s/%s" % (c.get("scenario"), c.get("name")))
    passed = [c for c in checks if isinstance(c, dict) and c.get("ok") is True and not c.get("skipped")]
    if not checks:
        errors.append("零执行：browser 未采集到任何断言")
    if not passed:
        errors.append("零执行：browser 无任何通过断言")
    manifest = br.get("manifest")
    if not isinstance(manifest, dict):
        errors.append("索引错误：browser/report.json 缺少 manifest（无法核对六尺寸证据）")
        return checks
    pages = manifest.get("pages")
    vps = manifest.get("viewports")
    if not isinstance(pages, list) or not pages:
        errors.append("索引错误：browser manifest.pages 缺失或为空")
        return checks
    if not isinstance(vps, list):
        errors.append("索引错误：browser manifest.viewports 缺失")
        return checks
    required = manifest.get("requiredMatrixViewports") or SIX_VIEWPORTS
    for vp in SIX_VIEWPORTS:
        if vp not in [str(v) for v in vps]:
            errors.append("索引错误：browser manifest 缺少六尺寸视口 %s" % vp)
    for page in pages:
        pk = page.get("key") if isinstance(page, dict) else (page if isinstance(page, str) else None)
        if not pk:
            errors.append("索引错误：browser manifest.pages 项缺少 key")
            continue
        for vp in required:
            ok = any(isinstance(c, dict) and c.get("scenario") == "matrix" and c.get("page") == pk
                     and str(c.get("vp")) == str(vp) and c.get("ok") is True and not c.get("skipped") for c in checks)
            if not ok:
                errors.append("六尺寸证据缺失：matrix/%s/%s" % (pk, vp))
    for sc in ("matrix", "states", "finance-ui", "attendance-ui", "print", "a11y", "refresh"):
        if any(isinstance(c, dict) and c.get("scenario") == sc for c in checks):
            if not any(isinstance(c, dict) and c.get("scenario") == sc and not c.get("skipped") for c in checks):
                errors.append("零执行：browser 场景 %s 无执行断言" % sc)
    if isinstance(br.get("summary"), dict):
        for key in ("failed",):
            if br["summary"].get(key, 0):
                errors.append("索引错误：browser summary.%s=%s" % (key, br["summary"].get(key)))
        if not br["summary"].get("total"):
            errors.append("零执行：browser summary.total 为 0")
    return checks


def main():
    errors = []
    fin, fin_path, fin_err = load_json("finance/results_finance.json")
    att, att_path, att_err = load_json("attendance/results_attendance.json")
    auth, auth_path, auth_err = load_json("auth/results_auth.json")
    br, br_path, br_err = load_json("browser/report.json")
    for err in (fin_err, att_err, auth_err, br_err):
        if err:
            errors.append(err)
    fin_items = validate_suite(fin, "finance", errors) if not fin_err else []
    att_items = validate_suite(att, "attendance", errors) if not att_err else []
    auth_items = validate_suite(auth, "auth", errors) if not auth_err else []
    br_checks = validate_browser(br, errors) if br is not None else []
    br_failed = sum(1 for c in br_checks if isinstance(c, dict) and not c.get("ok") and not c.get("skipped"))
    br_skipped = sum(1 for c in br_checks if isinstance(c, dict) and c.get("skipped"))
    br_info_skipped = sum(1 for c in br_checks if isinstance(c, dict) and c.get("skipped") and c.get("informational"))

    def suite_checks(items, groups, suite, path, command, present):
        out = []
        for g in groups:
            if not present:
                out.append({"name": "%s %s" % (suite, g), "status": "failed", "evidence": [os.path.relpath(path, E)],
                            "command": command, "detail": "索引错误：报告缺失或无法解析"})
                continue
            sel = [x for x in items if isinstance(x, dict) and str(x.get("group")) == g]
            if not sel:
                out.append({"name": "%s %s" % (suite, g), "status": "failed", "evidence": [os.path.relpath(path, E)],
                            "command": command, "detail": "零执行：结果组缺失（脚本未覆盖或未运行）"})
            else:
                bad = [x for x in sel if not x.get("ok") or (x.get("skipped") and not x.get("informational"))]
                out.append({"name": "%s %s (%d 断言)" % (suite, g, len(sel)),
                            "status": "failed" if bad else "passed",
                            "evidence": [os.path.relpath(path, E)], "command": command,
                            "detail": ("; ".join(x.get("name", "") for x in bad[:3]))[:400]})
        return out

    def browser_checks(rules):
        out = []
        for scenario, pages in rules:
            if br is None:
                out.append({"name": "browser %s %s" % (scenario, ",".join(pages or ["all"])), "status": "failed",
                            "evidence": ["browser/report.json"], "command": "node docker/verify/qa/phase3/browser/phase3.mjs",
                            "detail": "索引错误：浏览器报告缺失或无法解析"})
                continue
            sel = [c for c in br_checks if isinstance(c, dict) and c.get("scenario") == scenario and (pages is None or c.get("page") in pages)]
            if not sel:
                out.append({"name": "browser %s %s" % (scenario, ",".join(pages or ["all"])), "status": "failed",
                            "evidence": ["browser/report.json"], "command": "node docker/verify/qa/phase3/browser/phase3.mjs", "detail": "零执行：浏览器断言缺失"})
                continue
            bad = [c for c in sel if not c.get("ok") or (c.get("skipped") and not c.get("informational"))]
            out.append({"name": "browser %s %s (%d 断言)" % (scenario, ",".join(pages or ["all"]), len(sel)),
                        "status": "failed" if bad else "passed",
                        "evidence": ["browser/report.json", "browser/report.md"], "command": "node docker/verify/qa/phase3/browser/phase3.mjs",
                        "detail": ("; ".join(c.get("name", "") for c in bad[:3]))[:400]})
        return out

    items = []
    n_pass = n_fail = n_not = 0
    # A non-empty group alone is insufficient: require each projection, every
    # destination and the four writes. Skipped notes never count as evidence.
    oa32_required = {
        "A15": ["A15 本人待归还摘要含金额与笔数", "A15 本人近13周热力图范围与天数正确", "A15 同一热力图响应含本月出勤摘要"],
        "workbench": ["OA32 own pending amount and count match API", "OA32 recent thirteen week heatmap matches API",
                      "OA32 month attendance summary matches API"] + [
                          "OA32 detail navigation preserves query " + view for view in ("advance", "day", "month")],
        "workbench-actions": ["OA32 API-triggered %s: open overview automatically refetches and matches changed API" % action
                              for action in ("repayment confirmation", "refund", "correction approval", "settlement recalculation")],
    }

    for oid, desc, fgroups, brules in ITEMS:
        checks = suite_checks(fin_items, [g for g in fgroups if g.startswith("G")], "finance", fin_path,
                              "python3 docker/verify/qa/phase3/finance_api_qa.py", fin is not None)
        checks += suite_checks(att_items, [g for g in fgroups if g.startswith("A")], "attendance", att_path,
                               "python3 docker/verify/qa/phase3/attendance_api_qa.py", att is not None)
        checks += browser_checks(brules)
        if oid == "OA-32":
            for group, names in oa32_required.items():
                api = group == "A15"
                evidence = att_items if api else br_checks
                executed = {c.get("name") for c in evidence if isinstance(c, dict) and not c.get("skipped")
                            and c.get("ok") is True and (c.get("group") == group if api else
                                                       c.get("scenario") == group and c.get("page") == "overview")}
                for name in names:
                    checks.append({"name": name, "status": "passed" if name in executed else "failed",
                                   "evidence": ["attendance/results_attendance.json" if api else "browser/report.json"],
                                   "command": "python3 docker/verify/qa/phase3/attendance_api_qa.py" if api else
                                              "node docker/verify/qa/phase3/browser/phase3.mjs --scenarios=full",
                                   "detail": group if name in executed else "工作台必测断言未通过或零执行：" + group})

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
    auth_groups = sorted({str(x.get("group")) for x in auth_items if isinstance(x, dict)})
    auth_summary = {"present": auth is not None, "groups": auth_groups, "total": len(auth_items),
                    "failed": sum(1 for x in auth_items if isinstance(x, dict) and not x.get("ok"))}
    out = {
        "schema": "phase3-acceptance-index/2.0",
        "sha": SHA, "run_id": RUN_ID, "attempt": ATTEMPT,
        "generated_at": datetime.utcnow().isoformat() + "Z", "seed_version": SEED,
        "mode": "hosted" if os.environ.get("GITHUB_ACTIONS") == "true" else "local",
        "items": items, "summary": {"passed": n_pass, "failed": n_fail, "not_run": n_not, "errors": len(errors)},
        "errors": errors,
        "auth": auth_summary,
        "browser": {"reportPresent": bool(br), "total": len(br_checks), "failed": br_failed,
                    "skipped": br_skipped, "informationalSkipped": br_info_skipped,
                    "sixViewports": SIX_VIEWPORTS},
        "sources": {"finance": bool(fin), "attendance": bool(att), "browser": bool(br), "auth": bool(auth)},
    }
    with open(os.path.join(E, "acceptance-index.json"), "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    lines = ["# Phase3 验收索引（%s）" % out["generated_at"], "",
             "- SHA：%s；run_id：%s；attempt：%s；mode：%s" % (SHA, RUN_ID, ATTEMPT, out["mode"]),
             "- 汇总：pass %d / fail %d / not_run %d / index_errors %d" % (n_pass, n_fail, n_not, len(errors)),
             "- auth(AUD-02)：present=%s，groups=%s，total=%d，failed=%d" % (auth_summary["present"], ",".join(auth_groups), auth_summary["total"], auth_summary["failed"]),
             "- browser：report=%s，total=%d，failed=%d，skipped=%d（informational=%d）" % (bool(br), len(br_checks), br_failed, br_skipped, br_info_skipped), ""]
    if errors:
        lines.append("## 门禁错误（%d）" % len(errors))
        for err in errors:
            lines.append("- [failed] %s" % err)
        lines.append("")
    for it in items:
        lines.append("## %s — %s" % (it["id"], it["verdict"]))
        lines.append(it["acceptance"])
        for c in it["checks"]:
            lines.append("- [%s] %s；evidence=%s%s" % (c["status"], c["name"], ",".join(c["evidence"]), ("；" + c["detail"]) if c.get("detail") else ""))
        lines.append("")
    with open(os.path.join(E, "report.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    ok = not errors and n_fail == 0 and n_not == 0
    print("acceptance-index: %s pass=%d fail=%d not_run=%d errors=%d -> %s" %
          ("PASS" if ok else "FAIL", n_pass, n_fail, n_not, len(errors), os.path.join(E, "acceptance-index.json")))
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
