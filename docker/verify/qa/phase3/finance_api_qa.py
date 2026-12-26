#!/usr/bin/env python3
"""Issue 7 phase3 finance API acceptance (G1-G6, G9, G10 + X-cut).

All data is synthetic and lives in the isolated QA stack. Amounts are strings
with two decimals; every money write carries Idempotency-Key.
"""
import csv
import io
import json
import os
import sys
import traceback
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta
from decimal import Decimal, ROUND_HALF_UP

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from qa_api import (EVIDENCE, TOKENS, TODAY, Results, amount, as_num, call, create_and_approve_application,
                    dbvals, dstr, idem, near, one, redis_evict_qa_permission_caches, sql)

R = Results("finance")
START = dstr(TODAY - timedelta(days=60))
END = dstr(TODAY)
FIN = 9104
APP = 9101
PAYER_A = 9101
PAYER_B = 9102
PAYER_C = 9108
PAYER_D = 9109


def tok(u):
    return TOKENS.get(u)


def summary(token=None, params=None):
    p = {"startDate": START, "endDate": END}
    if params:
        p.update(params)
    r = call("GET", "/foray/procurement/stats/summary", token=token or tok(FIN), params=p)
    if not R.ok(r):
        raise RuntimeError("stats/summary failed: %s" % (r.get("msg"),))
    return r.get("data") or {}


def num(d, k):
    v = as_num(d.get(k))
    return 0.0 if v is None else v


def delta(before, after, keys):
    return {k: round(num(after, k) - num(before, k), 2) for k in keys}


def my_summary(uid):
    r = call("GET", "/foray/procurement/advance/my-summary", token=tok(uid))
    if not R.ok(r):
        raise RuntimeError("my-summary %s failed: %s" % (uid, r.get("msg")))
    return r.get("data") or {}


def new_app(amount_value, key="f"):
    return create_and_approve_application(APP, 9103, key, amount_value)


def register(app_id, actual, purchaser, pay_method, payments, as_user=FIN, idem_tag=None, purchase_date=None,
             expect_ok=True, label=""):
    body = {
        "applicationId": app_id, "actualAmount": amount(actual), "purchaserUserId": purchaser,
        "purchaseDate": purchase_date or dstr(TODAY), "payMethod": pay_method,
        "payments": payments, "remark": "QA7 合成验收" + label,
    }
    r = call("POST", "/foray/procurement/purchase/register", token=tok(as_user), body=body,
             idem=idem(idem_tag or ("reg-%s-%s" % (app_id, actual))))
    if expect_ok and not R.ok(r):
        raise RuntimeError("register failed app=%s: http=%s code=%s msg=%s" % (app_id, r.get("http"), r.get("code"), r.get("msg")))
    return r


def payments_of(purchase_id):
    rows = dbvals("SELECT id,source_type,IFNULL(payer_user_id,0),amount FROM foray_procurement_payment WHERE purchase_id=%d AND deleted=0 ORDER BY id" % purchase_id)
    return [{"id": int(x[0]), "sourceType": x[1], "payer": int(x[2]), "amount": float(x[3])} for x in rows]


def repayment_create(payer, total, items, as_user=FIN, idem_tag=None, date=None, expect_ok=True):
    body = {"payerUserId": payer, "repaymentDate": date or dstr(TODAY), "totalAmount": amount(total),
            "items": [{"paymentId": pid, "amount": amount(v)} for pid, v in items], "remark": "QA7 合成归还"}
    r = call("POST", "/foray/procurement/repayment/create", token=tok(as_user), body=body, idem=idem(idem_tag or "rep-%s-%s" % (payer, total)))
    if expect_ok and not R.ok(r):
        raise RuntimeError("repayment create failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return r


def repayment_id_of(r):
    d = r.get("data") or {}
    if isinstance(d, dict) and d.get("id"):
        return int(d["id"])
    return None


def confirm(rid, as_user, idem_tag=None, expect_ok=True, extra=None):
    body = {"repaymentId": rid}
    if extra:
        body.update(extra)
    r = call("POST", "/foray/procurement/repayment/confirm", token=tok(as_user), body=body, idem=idem(idem_tag or "confirm-%s-%s" % (rid, as_user)))
    if expect_ok and not R.ok(r):
        raise RuntimeError("confirm failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return r


def advance_get(payment_id, as_user=FIN):
    r = call("GET", "/foray/procurement/advance/get", token=tok(as_user), params={"paymentId": payment_id})
    if not R.ok(r):
        raise RuntimeError("advance/get failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return r.get("data") or {}


def advance_rows(as_user, params=None):
    p = {"pageNo": 1, "pageSize": 100}
    if params:
        p.update(params)
    r = call("GET", "/foray/procurement/advance/page", token=tok(as_user), params=p)
    if not R.ok(r):
        raise RuntimeError("advance/page failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return ((r.get("data") or {}).get("list") or [])


def pick(rows, **kv):
    for row in rows or []:
        if all(str(row.get(k)) == str(v) for k, v in kv.items()):
            return row
    return None


def repayment_get(rid, as_user=FIN):
    r = call("GET", "/foray/procurement/repayment/get", token=tok(as_user), params={"id": rid})
    if not R.ok(r):
        raise RuntimeError("repayment/get failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return r.get("data") or {}


def repayment_rows(as_user, params=None):
    p = {"pageNo": 1, "pageSize": 100}
    if params:
        p.update(params)
    r = call("GET", "/foray/procurement/repayment/page", token=tok(as_user), params=p)
    if not R.ok(r):
        raise RuntimeError("repayment/page failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return ((r.get("data") or {}).get("list") or [])


def ledger_rows(payment_id, biz_type=None):
    p = {"paymentId": payment_id, "pageNo": 1, "pageSize": 100}
    if biz_type:
        p["bizType"] = biz_type
    r = call("GET", "/foray/procurement/ledger/page", token=tok(FIN), params=p)
    if not R.ok(r):
        raise RuntimeError("ledger/page failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return ((r.get("data") or {}).get("list") or [])


def refund_create(app_id, total, allocations, as_user=FIN, idem_tag=None, date=None, reason="QA7 合成退款", expect_ok=True):
    body = {"applicationId": app_id, "refundDate": date or dstr(TODAY), "totalAmount": amount(total),
            "reason": reason, "allocations": allocations}
    r = call("POST", "/foray/procurement/refund/create", token=tok(as_user), body=body, idem=idem(idem_tag or "refund-%s-%s" % (app_id, total)))
    if expect_ok and not R.ok(r):
        raise RuntimeError("refund failed: http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")))
    return r


def test_g1_g3():
    print("== G1/G2/G3 归还/确认/退款闭环 ==", flush=True)
    base = summary()
    app_id = new_app(2000, "g1")
    r = register(app_id, 1380, APP, "MIXED", [
        {"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": "800.00", "paidAt": dstr(TODAY) + " 10:00:00"},
        {"sourceType": "PERSONAL", "payerUserId": PAYER_B, "amount": "380.00", "paidAt": dstr(TODAY) + " 10:05:00"},
        {"sourceType": "PUBLIC", "amount": "200.00", "paidAt": dstr(TODAY) + " 10:10:00"},
    ], as_user=APP, idem_tag="g1-reg", label="G1")
    R.expect_ok("G1 采购登记(申请人本人,25730) 1380", r, "G1")
    pid = one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id)
    pays = payments_of(int(pid))
    R.check("G1 支付 3 笔(800+380+200)", len(pays) == 3 and near(sum(p["amount"] for p in pays), 1380), pays, "G1")
    p_a = next(p["id"] for p in pays if p["sourceType"] == "PERSONAL" and p["payer"] == PAYER_A)
    p_b = next(p["id"] for p in pays if p["payer"] == PAYER_B)
    s1 = summary()
    d = delta(base, s1, ["purchasePaidTotal", "netSpendTotal", "personalPaidTotal", "personalNetAdvanceTotal",
                         "publicNetSpendTotal", "teamOutstandingTotal", "confirmedReturnedTotal", "pendingConfirmTotal"])
    R.check("G1 统计 delta 采购 1380/个人 1180/公款 200/应付 1180",
            near(d["purchasePaidTotal"], 1380) and near(d["netSpendTotal"], 1380) and near(d["personalPaidTotal"], 1180)
            and near(d["publicNetSpendTotal"], 200) and near(d["teamOutstandingTotal"], 1180),
            d, "G1")
    # G2: 9101 repayment 300 created by finance, not confirmed yet.
    rr = repayment_create(PAYER_A, 300, [(p_a, 300)], idem_tag="g2-rep")
    rid = repayment_id_of(rr)
    R.check("G2 归还登记 300 成功", R.ok(rr) and rid is not None, "http=%s code=%s id=%s" % (rr.get("http"), rr.get("code"), rid), "G2")
    ms_before = my_summary(PAYER_A)
    R.check("G2 确认前 9101 应付 800/待确认 300/净垫付 800",
            near(as_num(ms_before.get("pendingReturnAmount")), 800) and near(as_num(ms_before.get("pendingConfirmAmount")), 300)
            and near(as_num(ms_before.get("netAdvance")), 800), ms_before, "G2")
    s2 = summary()
    d2 = delta(s1, s2, ["pendingConfirmTotal", "teamOutstandingTotal", "confirmedReturnedTotal"])
    R.check("G2 确认前 delta 待确认 300，应付仍 1180，已确认 0",
            near(d2["pendingConfirmTotal"], 300) and near(d2["teamOutstandingTotal"], 0) and near(d2["confirmedReturnedTotal"], 0), d2, "G2")
    cr = confirm(rid, PAYER_A, idem_tag="g2-confirm")
    R.expect_ok("G2 payer 本人确认 300", cr, "G2")
    ms_after = my_summary(PAYER_A)
    R.check("G2 确认后 9101 已确认 300/应付 500/待确认 0",
            near(as_num(ms_after.get("confirmedReturnedAmount")), 300) and near(as_num(ms_after.get("pendingReturnAmount")), 500)
            and near(as_num(ms_after.get("pendingConfirmAmount")), 0), ms_after, "G2")
    s3 = summary()
    d3 = delta(s2, s3, ["pendingConfirmTotal", "teamOutstandingTotal", "confirmedReturnedTotal"])
    R.check("G2 确认后 delta 已确认+300/应付-300/待确认-300",
            near(d3["confirmedReturnedTotal"], 300) and near(d3["teamOutstandingTotal"], -300) and near(d3["pendingConfirmTotal"], -300), d3, "G2")
    # G3: refund 100 to 9101 payment.
    rf = refund_create(app_id, 100, [{"paymentId": p_a, "amount": "100.00", "sourceType": "PERSONAL"}], idem_tag="g3-refund")
    R.expect_ok("G3 财务退款 100 (25739+realFinance)", rf, "G3")
    s4 = summary()
    d4 = delta(s3, s4, ["refundTotal", "netSpendTotal", "personalNetAdvanceTotal", "teamOutstandingTotal", "confirmedReturnedTotal", "publicNetSpendTotal"])
    R.check("G3 delta 退款 100/净支出-100/个人净垫付-100/应付-100",
            near(d4["refundTotal"], 100) and near(d4["netSpendTotal"], -100) and near(d4["personalNetAdvanceTotal"], -100)
            and near(d4["teamOutstandingTotal"], -100), d4, "G3")
    ms3 = my_summary(PAYER_A)
    ms4 = my_summary(PAYER_B)
    R.check("G3 9101 净垫付 700/已确认 300/应付 400；9102 应付 380",
            near(as_num(ms3.get("netAdvance")), 700) and near(as_num(ms3.get("confirmedReturnedAmount")), 300)
            and near(as_num(ms3.get("pendingReturnAmount")), 400) and near(as_num(ms4.get("pendingReturnAmount")), 380),
            {"a": ms3, "b": ms4}, "G3")
    return app_id, p_a, p_b


def test_g4():
    print("== G4 已确认后退款转应收 ==", flush=True)
    base = summary()
    app_id = new_app(600, "g4")
    r = register(app_id, 500, PAYER_C, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_C, "amount": "500.00"}],
                 as_user=FIN, idem_tag="g4-reg", label="G4")
    R.expect_ok("G4 realFinance 代登记 500 (purchaser=9108)", r, "G4")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p_c = payments_of(pid)[0]["id"]
    rr = repayment_create(PAYER_C, 500, [(p_c, 500)], idem_tag="g4-rep")
    rid = repayment_id_of(rr)
    R.expect_ok("G4 归还登记 500", rr, "G4")
    R.expect_ok("G4 payer 9108 确认 500", confirm(rid, PAYER_C, "g4-confirm"), "G4")
    R.expect_ok("G4 退款 100 (已结清后必须转应收,不得负数/不冲他单)",
                refund_create(app_id, 100, [{"paymentId": p_c, "amount": "100.00", "sourceType": "PERSONAL"}], idem_tag="g4-refund"), "G4")
    ms = my_summary(PAYER_C)
    R.check("G4 9108 已确认 500/应付 0/应收 100",
            near(as_num(ms.get("confirmedReturnedAmount")), 500) and near(as_num(ms.get("pendingReturnAmount")), 0)
            and near(as_num(ms.get("receivableAmount")), 100), ms, "G4")
    s = summary()
    d = delta(base, s, ["purchasePaidTotal", "refundTotal", "netSpendTotal", "confirmedReturnedTotal", "teamOutstandingTotal", "teamReceivableTotal"])
    R.check("G4 delta 采购 500/退款 100/已确认 500/应付 0/应收 100",
            near(d["purchasePaidTotal"], 500) and near(d["refundTotal"], 100) and near(d["confirmedReturnedTotal"], 500)
            and near(d["teamOutstandingTotal"], 0) and near(d["teamReceivableTotal"], 100), d, "G4")
    # refund over remaining net 400 -> 401 rejected
    ro = refund_create(app_id, 401, [{"paymentId": p_c, "amount": "401.00", "sourceType": "PERSONAL"}], idem_tag="g4-over", expect_ok=False)
    R.check("G4b 退款 401 超出剩余净额 400 被拒", not R.ok(ro), "http=%s code=%s msg=%s" % (ro.get("http"), ro.get("code"), ro.get("msg")), "G4")
    # refund remaining 400 while receivable already 100: net 400->0, R=max(0,C-net)=500;
    # createdReceivableAmount=400 (A1 §4.5: R_new-R_old). Receivable grows, never truncates.
    R.expect_ok("G4b 剩余 400 退款成功", refund_create(app_id, 400, [{"paymentId": p_c, "amount": "400.00", "sourceType": "PERSONAL"}], idem_tag="g4-refund2"), "G4")
    ms2 = my_summary(PAYER_C)
    R.check("G4b 再退 400 后应收 500（R=max(0,C-net)，不截断/不扣他人）",
            near(as_num(ms2.get("receivableAmount")), 500) and near(as_num(ms2.get("pendingReturnAmount")), 0), ms2, "G4")


def test_g5():
    print("== G5 并发登记（待确认占用可登记额） ==", flush=True)
    app_id = new_app(200, "g5")
    r = register(app_id, 100, PAYER_D, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_D, "amount": "100.00"}],
                 as_user=FIN, idem_tag="g5-reg", label="G5")
    R.expect_ok("G5 支付 100", r, "G5")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p_d = payments_of(pid)[0]["id"]

    def attempt(i):
        return repayment_create(PAYER_D, 80, [(p_d, 80)], idem_tag="g5-race-%d" % i, expect_ok=False)

    with ThreadPoolExecutor(max_workers=2) as ex:
        rs = list(ex.map(attempt, [1, 2]))
    okc = sum(1 for x in rs if R.ok(x))
    R.check("G5 两并发归还 80 仅 1 成功（可用额 100+80>100）", okc == 1, [(x.get("http"), x.get("code"), x.get("msg")) for x in rs], "G5")
    ms = my_summary(PAYER_D)
    R.check("G5 待确认 80，可登记 20",
            near(as_num(ms.get("pendingConfirmAmount")), 80) and near(as_num(ms.get("pendingReturnAmount")), 100)
            and near(as_num(ms.get("netAdvance")), 100), ms, "G5")
    r20 = repayment_create(PAYER_D, 20, [(p_d, 20)], idem_tag="g5-20", expect_ok=False)
    R.expect_ok("G5 可登记余 20 的归还成功", r20, "G5")
    r21 = repayment_create(PAYER_D, 1, [(p_d, 1)], idem_tag="g5-1", expect_ok=False)
    R.check("G5 可登记 0 后归还 1 被拒", not R.ok(r21), "http=%s code=%s msg=%s" % (r21.get("http"), r21.get("code"), r21.get("msg")), "G5")


def test_g5b():
    print("== G5b 确认后冲销：冻结恢复/可登记/跨服务一致 ==", flush=True)
    # 9109 already carries G5 data; use 9112 (login-only, no fund role) as the clean payer so
    # the balance assertions are absolute. 100 paid -> 80 confirmed -> reverse the 80.
    payer = 9112
    app_id = new_app(100, "g5b")
    base = summary()
    r = register(app_id, 100, payer, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": payer, "amount": "100.00"}],
                 as_user=FIN, idem_tag="g5b-reg", label="G5b")
    R.expect_ok("G5b 支付 100", r, "G5b")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p = payments_of(pid)[0]["id"]
    ms0 = my_summary(payer)
    R.check("G5b 登记后 已确认 0/未结 100/待确认 0/净垫付 100",
            near(as_num(ms0.get("confirmedReturnedAmount")), 0) and near(as_num(ms0.get("pendingReturnAmount")), 100)
            and near(as_num(ms0.get("pendingConfirmAmount")), 0) and near(as_num(ms0.get("netAdvance")), 100), ms0, "G5b")
    rr = repayment_create(payer, 80, [(p, 80)], idem_tag="g5b-rep")
    rid = repayment_id_of(rr)
    R.expect_ok("G5b 归还登记 80", rr, "G5b")
    R.expect_ok("G5b 确认 80", confirm(rid, payer, idem_tag="g5b-confirm"), "G5b")
    ms = my_summary(payer)
    R.check("G5b 确认后 已确认 80/未结 20/待确认 0",
            near(as_num(ms.get("confirmedReturnedAmount")), 80) and near(as_num(ms.get("pendingReturnAmount")), 20)
            and near(as_num(ms.get("pendingConfirmAmount")), 0), ms, "G5b")
    rows = ledger_rows(p, "REPAYMENT_CONFIRMED")
    R.check("G5b 已确认流水可查且金额 80", bool(rows) and near(as_num(rows[0].get("amount")), 80)
            and rows[0].get("bizType") == "REPAYMENT_CONFIRMED", rows[:1], "G5b")
    if not rows:
        return
    entry = rows[0]
    entry_id = int(entry["id"])
    rv = call("POST", "/foray/procurement/ledger/reverse", token=tok(FIN),
              body={"entryId": entry_id, "amount": "80.00", "reason": "QA7 确认后冲销"}, idem=idem("g5b-reverse"))
    R.expect_ok("G5b 冲销已确认 80", rv, "G5b")
    if not R.ok(rv):
        return
    ms2 = my_summary(payer)
    # 冲销确认 80 后按 A1 §4.2 复算：A_eff=100, net=100, C=0, open=80 => F=80, U=100,
    # pendingConfirm=min(F,U)=80, available=20, D=max(0,F-U)=0（非冻结/冲突 0）。
    R.check("G5b 冲销后 已确认 0/未结 100/冻结 80（1 单）/净垫付 100/非冻结 0",
            near(as_num(ms2.get("confirmedReturnedAmount")), 0) and near(as_num(ms2.get("pendingReturnAmount")), 100)
            and near(as_num(ms2.get("pendingConfirmAmount")), 80) and near(as_num(ms2.get("pendingConfirmCount")), 1)
            and near(as_num(ms2.get("netAdvance")), 100)
            and near(as_num(ms2.get("totalPaid")), 100) and near(as_num(ms2.get("disputedAmount")), 0), ms2, "G5b")
    R.check("G5b 冲销后 可登记 20（待归还 100−待确认 80=20；非冻结 0）",
            near(as_num(ms2.get("pendingReturnAmount")) - as_num(ms2.get("pendingConfirmAmount")), 20)
            and near(as_num(ms2.get("disputedAmount")), 0)
            and str(ms2.get("pendingConfirmReturnId")) == str(rid), ms2, "G5b")
    # 列表 / 明细 / 归还单 / 流水 / 统计 / 对账 全部同口径
    row = advance_get(p, as_user=payer)
    R.check("G5b advance/get 冲销后 已确认 0/冻结 80/未结 100/可登记行状态 pending_confirm",
            near(as_num(row.get("originalAmount")), 100) and near(as_num(row.get("effectiveAmount")), 100)
            and near(as_num(row.get("netAmount")), 100) and near(as_num(row.get("confirmedReturnedAmount")), 0)
            and near(as_num(row.get("pendingConfirmAmount")), 80) and near(as_num(row.get("outstandingAmount")), 100)
            and near(as_num(row.get("conflictAmount")), 0) and near(as_num(row.get("receivableAmount")), 0)
            and row.get("status") == "pending_confirm" and str(row.get("returnId")) == str(rid), row, "G5b")
    lrow = pick(advance_rows(payer, {"payerUserId": payer}), paymentId=p)
    R.check("G5b advance/page 列表行与明细一致",
            bool(lrow) and near(as_num(lrow.get("pendingConfirmAmount")), 80)
            and near(as_num(lrow.get("outstandingAmount")), 100) and lrow.get("status") == "pending_confirm",
            lrow, "G5b")
    rep = repayment_get(rid, as_user=payer)
    item = (rep.get("items") or [{}])[0]
    R.check("G5b repayment/get 确认已冲销回 PENDING_CONFIRM，item 已确认 0/冻结 0",
            rep.get("status") == "PENDING_CONFIRM" and near(as_num(rep.get("totalAmount")), 80)
            and near(as_num(item.get("amount")), 80) and near(as_num(item.get("confirmedAmount")), 0)
            and near(as_num(item.get("disputedAmount")), 0) and near(as_num(item.get("conflictAmount")), 0)
            and item.get("status") == "PENDING_CONFIRM", rep, "G5b")
    rrow = pick(repayment_rows(payer, {"payerUserId": payer}), id=rid)
    R.check("G5b repayment/page 列表行状态与明细一致",
            bool(rrow) and rrow.get("status") == "PENDING_CONFIRM"
            and near(as_num(rrow.get("totalAmount")), 80), rrow, "G5b")
    lrows = ledger_rows(p)
    orig = pick(lrows, id=entry_id)
    rev = next((x for x in lrows if x.get("bizType") == "REVERSAL" and str(x.get("reversalOfId")) == str(entry_id)), None)
    R.check("G5b 流水保留原确认流水且累计已冲销 80，新增 REVERSAL 80",
            bool(orig) and orig.get("bizType") == "REPAYMENT_CONFIRMED" and str(orig.get("result")) == "SUCCESS"
            and near(as_num(orig.get("reversedAmount")), 80)
            and bool(rev) and near(as_num(rev.get("amount")), 80)
            and near(as_num(rev.get("reversedAmount")), 80), {"original": orig, "reversal": rev}, "G5b")
    s1 = summary()
    d = delta(base, s1, ["purchasePaidTotal", "refundTotal", "netSpendTotal", "confirmedReturnedTotal",
                         "pendingConfirmTotal", "teamOutstandingTotal", "teamReceivableTotal",
                         "personalPaidTotal", "personalNetAdvanceTotal"])
    R.check("G5b 统计 delta 采购 100/退款 0/已确认 0/待确认 80/未结 100/应收 0/净垫付 100",
            near(d["purchasePaidTotal"], 100) and near(d["refundTotal"], 0) and near(d["netSpendTotal"], 100)
            and near(d["confirmedReturnedTotal"], 0) and near(d["pendingConfirmTotal"], 80)
            and near(d["teamOutstandingTotal"], 100) and near(d["teamReceivableTotal"], 0)
            and near(d["personalPaidTotal"], 100) and near(d["personalNetAdvanceTotal"], 100), d, "G5b")
    rchk = call("GET", "/foray/procurement/reconcile/check", token=tok(FIN), params={"applicationId": app_id})
    R.check("G5b reconcile/check 复算无 violation",
            R.ok(rchk) and (rchk.get("data") or {}).get("ok") is True
            and not ((rchk.get("data") or {}).get("violations") or []), rchk, "G5b")
    # 可登记 20：21 被拒（E117）且不新增归还；20 成功；之后 1 被拒
    nrep0 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    r21 = repayment_create(payer, 21, [(p, 21)], idem_tag="g5b-over", expect_ok=False)
    nrep1 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    R.check("G5b 可登记 20 时归还 21 被拒（FUND_REPAYMENT_EXCEEDS_AVAILABLE=1020000117）且不落单",
            not R.ok(r21) and r21.get("code") == 1020000117 and nrep1 == nrep0, r21, "G5b")
    r20 = repayment_create(payer, 20, [(p, 20)], idem_tag="g5b-20")
    R.expect_ok("G5b 可登记 20 的归还成功", r20, "G5b")
    ms3 = my_summary(payer)
    # 原 80 单 + 新增 20 单：两单均有 pendingConfirm>0 => count=2，pendingConfirmReturnId 按 A1 §6.1 置空。
    R.check("G5b 余 20 登记后 待确认 100（2 单，返回 id 置空）/可登记 0",
            near(as_num(ms3.get("confirmedReturnedAmount")), 0) and near(as_num(ms3.get("pendingReturnAmount")), 100)
            and near(as_num(ms3.get("pendingConfirmAmount")), 100)
            and near(as_num(ms3.get("pendingConfirmCount")), 2)
            and "pendingConfirmReturnId" in ms3 and ms3.get("pendingConfirmReturnId") is None
            and near(as_num(ms3.get("pendingReturnAmount")) - as_num(ms3.get("pendingConfirmAmount")), 0), ms3, "G5b")
    r1 = repayment_create(payer, 1, [(p, 1)], idem_tag="g5b-1", expect_ok=False)
    R.check("G5b 可登记 0 后归还 1 被拒（E117）", not R.ok(r1) and r1.get("code") == 1020000117, r1, "G5b")


def test_g5c():
    print("== G5c 部分冲销确认 1000 冲 400：冻结 400/退款冲突/不得重复归还 ==", flush=True)
    payer = 9112
    base = summary()
    ms0 = my_summary(payer)
    app_id = new_app(1000, "g5c")
    r = register(app_id, 1000, payer, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": payer, "amount": "1000.00"}],
                 as_user=FIN, idem_tag="g5c-reg", label="G5c")
    R.expect_ok("G5c 支付 1000", r, "G5c")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p = payments_of(pid)[0]["id"]
    rr = repayment_create(payer, 1000, [(p, 1000)], idem_tag="g5c-rep")
    rid = repayment_id_of(rr)
    R.expect_ok("G5c 归还登记 1000", rr, "G5c")
    R.expect_ok("G5c 确认 1000", confirm(rid, payer, idem_tag="g5c-confirm"), "G5c")
    rows = ledger_rows(p, "REPAYMENT_CONFIRMED")
    R.check("G5c 已确认流水金额 1000", bool(rows) and near(as_num(rows[0].get("amount")), 1000), rows[:1], "G5c")
    if not rows:
        return
    rv = call("POST", "/foray/procurement/ledger/reverse", token=tok(FIN),
              body={"entryId": rows[0]["id"], "amount": "400.00", "reason": "QA7 部分冲销确认"}, idem=idem("g5c-reverse"))
    R.expect_ok("G5c 部分冲销 400 成功", rv, "G5c")
    if not R.ok(rv):
        return
    ms1 = my_summary(payer)
    R.check("G5c 部分冲销后 delta 已确认 600/待确认 400/未结 400/净垫付 1000",
            near(as_num(ms1.get("confirmedReturnedAmount")) - as_num(ms0.get("confirmedReturnedAmount")), 600)
            and near(as_num(ms1.get("pendingConfirmAmount")) - as_num(ms0.get("pendingConfirmAmount")), 400)
            and near(as_num(ms1.get("pendingReturnAmount")) - as_num(ms0.get("pendingReturnAmount")), 400)
            and near(as_num(ms1.get("netAdvance")) - as_num(ms0.get("netAdvance")), 1000), ms1, "G5c")
    row = advance_get(p, as_user=payer)
    R.check("G5c advance/get 部分冲销后 已确认 600/冻结 400/未结 400/可登记 0",
            near(as_num(row.get("originalAmount")), 1000) and near(as_num(row.get("confirmedReturnedAmount")), 600)
            and near(as_num(row.get("pendingConfirmAmount")), 400) and near(as_num(row.get("outstandingAmount")), 400)
            and near(as_num(row.get("conflictAmount")), 0) and near(as_num(row.get("receivableAmount")), 0)
            and row.get("status") == "pending_confirm", row, "G5c")
    rep = repayment_get(rid, as_user=payer)
    item = (rep.get("items") or [{}])[0]
    R.check("G5c repayment/get 部分确认：header/item PARTIAL_CONFIRM，已确认 600/冻结 0",
            rep.get("status") == "PARTIAL_CONFIRM" and item.get("status") == "PARTIAL_CONFIRM"
            and near(as_num(item.get("confirmedAmount")), 600) and near(as_num(item.get("conflictAmount")), 0)
            and near(as_num(item.get("disputedAmount")), 0), rep, "G5c")
    lrow = pick(advance_rows(payer, {"payerUserId": payer}), paymentId=p)
    rrow = pick(repayment_rows(payer, {"payerUserId": payer}), id=rid)
    R.check("G5c 部分冲销后 advance/page 与 repayment/page 列表与明细一致",
            bool(lrow) and near(as_num(lrow.get("pendingConfirmAmount")), 400)
            and near(as_num(lrow.get("outstandingAmount")), 400)
            and near(as_num(lrow.get("conflictAmount")), 0) and lrow.get("status") == "pending_confirm"
            and bool(rrow) and rrow.get("status") == "PARTIAL_CONFIRM"
            and near(as_num(rrow.get("totalAmount")), 1000),
            {"advance": lrow, "repayment": rrow}, "G5c")
    lrows = ledger_rows(p)
    orig = pick(lrows, id=rows[0].get("id"))
    rev = next((x for x in lrows if x.get("bizType") == "REVERSAL" and str(x.get("reversalOfId")) == str(rows[0].get("id"))), None)
    R.check("G5c 部分冲销流水：原确认流水累计已冲销 400，新增 REVERSAL 400",
            bool(orig) and orig.get("bizType") == "REPAYMENT_CONFIRMED"
            and near(as_num(orig.get("reversedAmount")), 400)
            and bool(rev) and near(as_num(rev.get("amount")), 400)
            and near(as_num(rev.get("reversedAmount")), 400), {"original": orig, "reversal": rev}, "G5c")
    # 部分冲销后 U=400、F=400：可登记 max(0,U-F)=0，再归还 1 应 E117 且不落单。
    nrep0 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    r1 = repayment_create(payer, 1, [(p, 1)], idem_tag="g5c-over-1", expect_ok=False)
    nrep1 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    R.check("G5c 部分冲销后 可登记 0；归还 1 被拒（E117）且不落单",
            not R.ok(r1) and r1.get("code") == 1020000117 and nrep1 == nrep0, r1, "G5c")
    s1 = summary()
    d = delta(base, s1, ["purchasePaidTotal", "refundTotal", "confirmedReturnedTotal", "pendingConfirmTotal",
                         "teamOutstandingTotal", "teamReceivableTotal", "personalNetAdvanceTotal"])
    R.check("G5c 部分冲销统计 delta 采购 1000/已确认 600/待确认 400/未结 400/应收 0/净垫付 1000",
            near(d["purchasePaidTotal"], 1000) and near(d["confirmedReturnedTotal"], 600)
            and near(d["pendingConfirmTotal"], 400) and near(d["teamOutstandingTotal"], 400)
            and near(d["teamReceivableTotal"], 0) and near(d["personalNetAdvanceTotal"], 1000), d, "G5c")
    # refund 400: net 1000->600, C 600 -> U=0, F=400 > U -> conflict D=400; R stays 0
    rf = refund_create(app_id, 400, [{"paymentId": p, "amount": "400.00", "sourceType": "PERSONAL"}], idem_tag="g5c-refund")
    R.expect_ok("G5c 退款 400 成功", rf, "G5c")
    rd = rf.get("data") or {}
    alloc = (rd.get("allocations") or [{}])[0]
    R.check("G5c 退款 allocation 已结清转冻结：appliedToOutstanding 400/createdConflict 400/createdReceivable 0",
            near(as_num(alloc.get("appliedToOutstanding")), 400) and near(as_num(alloc.get("createdConflictAmount")), 400)
            and near(as_num(alloc.get("createdReceivableAmount")), 0), rd, "G5c")
    row2 = advance_get(p, as_user=payer)
    R.check("G5c 退款后 advance/get 已确认 600/冻结/冲突 400/未结 0/应收 0",
            near(as_num(row2.get("refundedAmount")), 400) and near(as_num(row2.get("netAmount")), 600)
            and near(as_num(row2.get("confirmedReturnedAmount")), 600)
            and near(as_num(row2.get("pendingConfirmAmount")), 0) and near(as_num(row2.get("outstandingAmount")), 0)
            and near(as_num(row2.get("conflictAmount")), 400) and near(as_num(row2.get("receivableAmount")), 0)
            and row2.get("status") == "pending_confirm", row2, "G5c")
    rep2 = repayment_get(rid, as_user=payer)
    item2 = (rep2.get("items") or [{}])[0]
    R.check("G5c 退款后还款单：header/item PARTIAL_CONFIRM，item 冲突 400、已确认 600",
            rep2.get("status") == "PARTIAL_CONFIRM" and item2.get("status") == "PARTIAL_CONFIRM"
            and near(as_num(item2.get("confirmedAmount")), 600) and near(as_num(item2.get("conflictAmount")), 400)
            and near(as_num(item2.get("disputedAmount")), 0), rep2, "G5c")
    lrow2 = pick(advance_rows(payer, {"payerUserId": payer}), paymentId=p)
    rrow2 = pick(repayment_rows(payer, {"payerUserId": payer}), id=rid)
    R.check("G5c 退款后 advance/page 与 repayment/page 列表与明细一致",
            bool(lrow2) and near(as_num(lrow2.get("pendingConfirmAmount")), 0)
            and near(as_num(lrow2.get("outstandingAmount")), 0)
            and near(as_num(lrow2.get("conflictAmount")), 400) and lrow2.get("status") == "pending_confirm"
            and bool(rrow2) and rrow2.get("status") == "PARTIAL_CONFIRM"
            and near(as_num(rrow2.get("totalAmount")), 1000),
            {"advance": lrow2, "repayment": rrow2}, "G5c")
    ms2 = my_summary(payer)
    R.check("G5c 退款后 my-summary delta 已确认 600/待确认 0/待归还 0/净垫付 600/冲突 0",
            near(as_num(ms2.get("confirmedReturnedAmount")) - as_num(ms0.get("confirmedReturnedAmount")), 600)
            and near(as_num(ms2.get("pendingConfirmAmount")) - as_num(ms0.get("pendingConfirmAmount")), 0)
            and near(as_num(ms2.get("pendingReturnAmount")) - as_num(ms0.get("pendingReturnAmount")), 0)
            and near(as_num(ms2.get("netAdvance")) - as_num(ms0.get("netAdvance")), 600)
            and near(as_num(ms2.get("disputedAmount")), 0), ms2, "G5c")
    s2 = summary()
    d2 = delta(base, s2, ["purchasePaidTotal", "refundTotal", "netSpendTotal", "confirmedReturnedTotal",
                          "pendingConfirmTotal", "teamOutstandingTotal", "teamReceivableTotal", "personalNetAdvanceTotal"])
    R.check("G5c 退款后统计 delta 采购 1000/退款 400/净支出 600/已确认 600/待确认 0/未结 0/应收 0/净垫付 600",
            near(d2["purchasePaidTotal"], 1000) and near(d2["refundTotal"], 400) and near(d2["netSpendTotal"], 600)
            and near(d2["confirmedReturnedTotal"], 600) and near(d2["pendingConfirmTotal"], 0)
            and near(d2["teamOutstandingTotal"], 0) and near(d2["teamReceivableTotal"], 0)
            and near(d2["personalNetAdvanceTotal"], 600), d2, "G5c")
    # conflict record OPEN 400 (refund response + reconciliation/page)
    # A1 §6.5 冻结契约：receivables 为 ReconciliationVO 数组；先断言形状再遍历，避免非数组时整个套件中断。
    recv_raw = rd.get("receivables")
    recs = recv_raw if isinstance(recv_raw, list) else []
    rec = next((x for x in recs if isinstance(x, dict) and x.get("type") == "REFUND_CONFLICT"
                and str(x.get("repaymentId")) == str(rid) and near(as_num(x.get("amount")), 400)
                and x.get("status") == "OPEN"), None)
    R.check("G5c 退款响应 receivables 为数组且含 OPEN REFUND_CONFLICT 400，关联该还款单",
            isinstance(recv_raw, list) and bool(rec),
            recv_raw if not isinstance(recv_raw, list) else recs, "G5c")
    rp = call("GET", "/foray/procurement/reconciliation/page", token=tok(FIN),
              params={"applicationId": app_id, "paymentId": p, "type": "REFUND_CONFLICT", "status": "OPEN",
                      "pageNo": 1, "pageSize": 50})
    rrecs = ((rp.get("data") or {}).get("list") or []) if R.ok(rp) else []
    R.check("G5c reconciliation/page 可查同一 OPEN REFUND_CONFLICT 400",
            R.ok(rp) and any(isinstance(x, dict) and str(x.get("repaymentId")) == str(rid)
                             and near(as_num(x.get("amount")), 400)
                             and x.get("type") == "REFUND_CONFLICT" for x in rrecs), rp, "G5c")
    # 不得重复确认：冲突冻结 400 的 confirmable=open−conflict=0，再 confirm 应 E120 且不双写
    cdup = confirm(rid, payer, idem_tag="g5c-confirm-dup", expect_ok=False)
    ms3 = my_summary(payer)
    rep3 = repayment_get(rid, as_user=payer)
    item3 = (rep3.get("items") or [{}])[0]
    R.check("G5c 冻结 400 不可重复确认（FUND_REPAYMENT_NO_CONFIRMABLE=1020000120），已确认仍 600/冲突 400",
            not R.ok(cdup) and cdup.get("code") == 1020000120
            and near(as_num(ms3.get("confirmedReturnedAmount")) - as_num(ms0.get("confirmedReturnedAmount")), 600)
            and near(as_num(ms3.get("pendingConfirmAmount")) - as_num(ms0.get("pendingConfirmAmount")), 0)
            and near(as_num(item3.get("confirmedAmount")), 600) and near(as_num(item3.get("conflictAmount")), 400),
            {"confirm": {"http": cdup.get("http"), "code": cdup.get("code"), "msg": cdup.get("msg")},
             "my": ms3, "item": item3}, "G5c")
    # 不得重复归还：可登记 0，再归还 1 被拒且不落单
    nrep0 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    rdup = repayment_create(payer, 1, [(p, 1)], idem_tag="g5c-dup", expect_ok=False)
    nrep1 = int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE payer_user_id=%d" % payer))
    R.check("G5c 冲突冻结后可登记 0；再归还 1 被拒（E117）且不落单",
            not R.ok(rdup) and rdup.get("code") == 1020000117 and nrep1 == nrep0, rdup, "G5c")
    rchk = call("GET", "/foray/procurement/reconcile/check", token=tok(FIN), params={"applicationId": app_id})
    R.check("G5c reconcile/check 复算无 violation",
            R.ok(rchk) and (rchk.get("data") or {}).get("ok") is True
            and not ((rchk.get("data") or {}).get("violations") or []), rchk, "G5c")


def test_g6():
    print("== G6 幂等重放不双写 ==", flush=True)
    app_id = new_app(300, "g6")
    base = summary()
    body_pay = {"sourceType": "PERSONAL", "payerUserId": PAYER_B, "amount": "200.00"}
    r1 = call("POST", "/foray/procurement/purchase/register", token=tok(FIN), body={
        "applicationId": app_id, "actualAmount": "200.00", "purchaserUserId": PAYER_B,
        "purchaseDate": dstr(TODAY), "payMethod": "PERSONAL", "payments": [body_pay]}, idem=idem("g6-reg"))
    r2 = call("POST", "/foray/procurement/purchase/register", token=tok(FIN), body={
        "applicationId": app_id, "actualAmount": "200.00", "purchaserUserId": PAYER_B,
        "purchaseDate": dstr(TODAY), "payMethod": "PERSONAL", "payments": [body_pay]}, idem=idem("g6-reg"))
    R.check("G6 采购登记同键重放均成功且同一 purchase",
            R.ok(r1) and R.ok(r2) and (r1.get("data") or {}).get("id") == (r2.get("data") or {}).get("id"),
            {"1": (r1.get("code"), (r1.get("data") or {}).get("id")), "2": (r2.get("code"), (r2.get("data") or {}).get("id"))}, "G6")
    purchases = int(one("SELECT COUNT(*) FROM foray_procurement_purchase WHERE application_id=%d AND deleted=0" % app_id))
    R.check("G6 采购登记幂等：purchase 仅 1 条", purchases == 1, "purchases=%d" % purchases, "G6")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p = payments_of(pid)[0]["id"]
    rr1 = repayment_create(PAYER_B, 100, [(p, 100)], idem_tag="g6-rep")
    rr2 = repayment_create(PAYER_B, 100, [(p, 100)], idem_tag="g6-rep")
    rid1, rid2 = repayment_id_of(rr1), repayment_id_of(rr2)
    R.check("G6 归还同键重放：同一 repayment 且仅 1 条", R.ok(rr1) and R.ok(rr2) and rid1 == rid2 and
            int(one("SELECT COUNT(*) FROM foray_procurement_repayment WHERE id=%s AND deleted=0" % rid1)) == 1,
            {"id1": rid1, "id2": rid2}, "G6")
    c1 = confirm(rid1, PAYER_B, idem_tag="g6-confirm")
    c2 = confirm(rid1, PAYER_B, idem_tag="g6-confirm")
    R.check("G6 确认同键重放：均成功且已确认仅 100",
            R.ok(c1) and R.ok(c2) and near(as_num(my_summary(PAYER_B).get("confirmedReturnedAmount")), 100),
            {"c1": c1.get("code"), "c2": c2.get("code"), "ms": my_summary(PAYER_B)}, "G6")
    rf1 = refund_create(app_id, 50, [{"paymentId": p, "amount": "50.00", "sourceType": "PERSONAL"}], idem_tag="g6-refund")
    rf2 = refund_create(app_id, 50, [{"paymentId": p, "amount": "50.00", "sourceType": "PERSONAL"}], idem_tag="g6-refund")
    refunds = int(one("SELECT COUNT(*) FROM foray_procurement_refund WHERE application_id=%d AND reason LIKE 'QA7%%' AND deleted=0" % app_id))
    R.check("G6 退款同键重放：仅 1 条退款", R.ok(rf1) and R.ok(rf2) and refunds == 1, "refunds=%d" % refunds, "G6")
    s = summary()
    d = delta(base, s, ["purchasePaidTotal", "refundTotal", "confirmedReturnedTotal", "teamOutstandingTotal"])
    R.check("G6 最终统计只计一次：采购 200/退款 50/已确认 100/应付 50",
            near(d["purchasePaidTotal"], 200) and near(d["refundTotal"], 50) and near(d["confirmedReturnedTotal"], 100)
            and near(d["teamOutstandingTotal"], 50), d, "G6")
    # same key different digest -> 409
    rd = call("POST", "/foray/procurement/refund/create", token=tok(FIN), body={
        "applicationId": app_id, "refundDate": dstr(TODAY), "totalAmount": "51.00", "reason": "QA7 异摘要",
        "allocations": [{"paymentId": p, "amount": "51.00", "sourceType": "PERSONAL"}]}, idem=idem("g6-refund"))
    R.check("G6 同键异摘要 -> 409 或 1020000144", rd.get("http") == 409 or rd.get("code") == 1020000144,
            "http=%s code=%s msg=%s" % (rd.get("http"), rd.get("code"), rd.get("msg")), "G6")


def test_g7():
    print("== G7 统计/趋势/维度/账龄/导出 ==", flush=True)
    s = summary()
    params = {"startDate": START, "endDate": END}
    r = call("GET", "/foray/procurement/stats/trend", token=tok(FIN), params=dict(params, granularity="month"))
    R.expect_ok("G7 trend 可调用", r, "G7")
    rows = (r.get("data") or []) if R.ok(r) else []
    if isinstance(rows, dict):
        rows = rows.get("list") or []
    for k in ("purchasePaid", "refund", "netSpend"):
        total = round(sum(num(x, k) for x in rows), 2)
        key = {"purchasePaid": "purchasePaidTotal", "refund": "refundTotal", "netSpend": "netSpendTotal"}[k]
        R.check("G7 trend 合计 %s = summary.%s" % (k, key), near(total, num(s, key)), {"trend": total, "summary": num(s, key)}, "G7")
    for dim, key in (("member", "personalPaidTotal"), ("dept", "purchasePaidTotal"),
                     ("category", "purchasePaidTotal"), ("fundSource", "purchasePaidTotal"),
                     ("settleStatus", "teamOutstandingTotal")):
        r = call("GET", "/foray/procurement/stats/breakdown", token=tok(FIN), params=dict(params, dimension=dim))
        R.expect_ok("G7 breakdown %s 可调用" % dim, r, "G7")
        rows = (r.get("data") or []) if R.ok(r) else []
        if isinstance(rows, dict):
            rows = rows.get("list") or []
        total = round(sum(num(x, "amount") for x in rows), 2)
        R.check("G7 breakdown %s 合计 = summary.%s" % (dim, key), near(total, num(s, key)), {"sum": total, "summary": num(s, key), "rows": rows[:3]}, "G7")
        denominator = sum((Decimal(str(x["amount"])) for x in rows), Decimal(0))
        for row in rows:
            expected = (Decimal(str(row["amount"])) * 100 / denominator).quantize(
                Decimal("0.01"), rounding=ROUND_HALF_UP) if denominator else Decimal(0)
            R.check("G7 %s %s 占比按同维度总额计算" % (dim, row.get("key")),
                    row.get("sharePercent") is not None and Decimal(str(row["sharePercent"])) == expected,
                    {"row": row, "expected": str(expected)}, "G7")
    r = call("GET", "/foray/procurement/stats/aging", token=tok(FIN), params=dict(params, asOfDate=END))
    R.expect_ok("G7 aging 可调用", r, "G7")
    rows = (r.get("data") or []) if R.ok(r) else []
    if isinstance(rows, dict):
        rows = rows.get("list") or []
    buckets = [x.get("bucket") or x.get("label") for x in rows]
    total = round(sum(num(x, "amount") for x in rows), 2)
    R.check("G7 aging 固定分桶 0-7/8-30/31-60/60+", all(b in buckets for b in ("0-7", "8-30", "31-60", "60+")), buckets, "G7")
    R.check("G7 aging 合计 = teamOutstandingTotal", near(total, num(s, "teamOutstandingTotal")), {"sum": total, "summary": num(s, "teamOutstandingTotal")}, "G7")
    r = call("GET", "/foray/procurement/stats/export", token=tok(FIN), params=dict(params, dimension="member"))
    R.check("G7 export 返回 CSV", R.ok(r) or r.get("http") == 200, "http=%s code=%s" % (r.get("http"), r.get("code")), "G7")
    raw = r.get("raw") or b""
    text = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else str(raw)
    R.check("G7 export 含表头/TOTAL", "key,label,amount,count,share_percent" in text and "TOTAL,合计" in text, text[:200], "G7")
    csv_rows = list(csv.reader(io.StringIO(text.lstrip("\ufeff"))))
    widths = [len(row) for row in csv_rows if row]
    R.check("G7 CSV 每行列数与表头一致", bool(widths) and all(w == widths[0] for w in widths), widths, "G7")
    totals = [row for row in csv_rows[1:] if row and row[0] == "TOTAL"]
    R.check("G7 CSV TOTAL 行金额位于 amount 列",
            len(totals) == 1 and len(totals[0]) > 2 and bool(totals[0][2])
            and Decimal(totals[0][2]) == Decimal(str(s["personalPaidTotal"])), totals, "G7")
    with open(os.path.join(EVIDENCE, "export-g07.csv"), "w", encoding="utf-8") as f:
        f.write(text)
    try:
        import json as _json
        with open(os.path.join(EVIDENCE, "sql-oracle-g07.json"), "w", encoding="utf-8") as f:
            _json.dump({"summary": s, "asOfDate": END, "note": "QA 独立 API 汇总对账（字段直读 summary 与 trend/breakdown/aging 合计）"}, f, ensure_ascii=False, indent=1)
    except Exception:
        pass


    for scope, user, width, money_index, id_index in (
            ("my-", PAYER_A, 12, 8, 0), ("", FIN, 18, 14, 4)):
        prefix = "/foray/procurement/advance/" + scope
        page = call("GET", prefix + "page", token=tok(user), params=dict(params, pageNo=1, pageSize=100))
        R.expect_ok("G7 %s垫付列表可调用" % scope, page, "G7")
        listed = page.get("data") or {}
        lines = listed.get("list") or []
        export = call("GET", prefix + "export", token=tok(user), params=params)
        parsed = list(csv.reader(io.StringIO((export.get("raw") or b"").decode("utf-8-sig"))))
        shape_ok = export.get("http") == 200 and len(parsed) >= 3 and all(len(row) == width for row in parsed)
        R.check("G7 %s垫付 CSV 每行 %d 列" % (scope, width), shape_ok, [len(row) for row in parsed], "G7")
        if shape_ok:
            expected_ids = sorted(str(row["paymentId"]) for row in lines)
            exported_ids = sorted(row[id_index] for row in parsed[1:-1])
            R.check("G7 %s垫付列表和 CSV ID 集合一致" % scope,
                    bool(lines) and len(lines) == listed.get("total") and expected_ids == exported_ids,
                    {"list": expected_ids, "export": exported_ids}, "G7")
            expected_total = sum((Decimal(str(row["outstandingAmount"])) for row in lines), Decimal(0))
            footer = parsed[-1]
            R.check("G7 %s未结金额合计在第 %d 列" % (scope, money_index + 1),
                    parsed[0][money_index] == "outstandingAmount" and footer[:2] == ["TOTAL", "合计"]
                    and bool(footer[money_index]) and Decimal(footer[money_index]) == expected_total
                    and all(not cell for i, cell in enumerate(footer[2:], 2) if i != money_index), footer, "G7")


def test_g8():
    print("== G8 离队/转组历史保留 ==", flush=True)
    app_id = new_app(700, "g8")
    r = register(app_id, 600, PAYER_D, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_D, "amount": "600.00"}],
                 as_user=FIN, idem_tag="g8-reg", label="G8")
    R.expect_ok("G8 9109 垫付 600 登记成功", r, "G8")
    app_no = one("SELECT application_no FROM foray_procurement_application WHERE id=%d" % app_id)
    orig = dbvals("SELECT dept_id,status FROM system_users WHERE id=%d" % PAYER_D)
    R.check("G8 9109 初始启用且属 7101", bool(orig) and int(orig[0][1]) == 0 and str(orig[0][0]) == "7101", orig, "G8")
    before = summary()
    try:
        sql("UPDATE system_users SET dept_id=7102 WHERE id=%d" % PAYER_D)
        sql("UPDATE system_users SET status=1 WHERE id=%d" % PAYER_D)
        after = summary()
        R.check("G8 离队后团队未结仍含 600（不随用户禁用消失）", near(num(after, "teamOutstandingTotal") - num(before, "teamOutstandingTotal"), 0, 0.01),
                {"before": num(before, "teamOutstandingTotal"), "after": num(after, "teamOutstandingTotal")}, "G8")
        rp = call("GET", "/foray/procurement/advance/page", token=tok(FIN), params={"pageNo": 1, "pageSize": 20, "keyword": app_no})
        R.expect_ok("G8 财务仍可查历史垫付", rp, "G8")
        lst = ((rp.get("data") or {}).get("list") or []) if R.ok(rp) else []
        R.check("G8 历史垫付行保留且 payer=9109", any(int(x.get("payerUserId") or 0) == PAYER_D for x in lst), [x.get("paymentId") for x in lst[:5]], "G8")
        n = int(one("SELECT COUNT(*) FROM foray_procurement_payment WHERE payer_user_id=%d AND application_id=%d AND deleted=0" % (PAYER_D, app_id)))
        R.check("G8 离队未级联删除支付记录", n == 1, n, "G8")
    finally:
        sql("UPDATE system_users SET dept_id=7101 WHERE id=%d" % PAYER_D)
        sql("UPDATE system_users SET status=0 WHERE id=%d" % PAYER_D)


def test_g9_roles(app_ctx):
    print("== G9 权限矩阵 ==", flush=True)
    app_id = new_app(1000, "g9")
    # 9102 not applicant, not designated, not finance: register 403
    r = register(app_id, 100, PAYER_B, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_B, "amount": "100.00"}],
                 as_user=PAYER_B, idem_tag="g9-9102-reg", expect_ok=False)
    R.expect_forbidden("G9 9102(成员+25730) 非申请人登记 -> 403", r, "G9")
    r = register(app_id, 100, PAYER_D, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_D, "amount": "100.00"}],
                 as_user=PAYER_D, idem_tag="g9-9109-reg", expect_ok=False)
    R.expect_forbidden("G9 9109 非申请人登记 -> 403", r, "G9")
    for uid, label in ((9105, "9105 allFinance 只读"), (9106, "9106 经办无25730"), (9103, "9103 组长"), (9107, "9107 无资金")):
        r = register(app_id, 100, 9101, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": 9101, "amount": "100.00"}],
                     as_user=uid, idem_tag="g9-%s-reg" % uid, expect_ok=False)
        R.expect_forbidden("G9 %s 登记 -> 403" % label, r, "G9")
    # 9101 applicant can register (already covered G1); realFinance 9104 can register (G4/G5 covered).
    # G1's live PERSONAL payments survive G3; cleanup does not reset auto-increment.
    g1_app, p_a, p_b = app_ctx
    for uid in (9105, 9106, 9103, 9102):
        r = call("POST", "/foray/procurement/refund/create", token=tok(uid), body={
            "applicationId": g1_app, "refundDate": dstr(TODAY), "totalAmount": "1.00", "reason": "QA7 负例",
            "allocations": [{"paymentId": p_a, "amount": "1.00", "sourceType": "PERSONAL"}]}, idem=idem("g9-%s-refund" % uid))
        R.expect_forbidden("G9 %d 退款创建 -> 403" % uid, r, "G9")
    for uid in (9105, 9103, 9102):
        r = repayment_create(PAYER_B, 1, [(p_b, 1)], as_user=uid, idem_tag="g9-%s-rep" % uid, expect_ok=False)
        R.expect_forbidden("G9 %d 归还登记 -> 403" % uid, r, "G9")
    # 9106 holds role 25703, which carries 25733 repayment:create; it must pass
    # authorization but fail because PAYER_A's payment does not belong to PAYER_B.
    r = repayment_create(PAYER_B, 1, [(p_a, 1)], as_user=9106, idem_tag="g9-9106-rep", expect_ok=False)
    R.check("G9 9106 归还登记非 403（25703 自带 repayment:create，业务校验拒绝）",
            r.get("http") != 403 and str(r.get("code")) == "1020000115",
            "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "G9")
    # stats: 9105 read-only allowed; 9102/9103/9106 forbidden
    for uid, want in ((9105, True), (9104, True), (9102, False), (9103, False), (9106, False), (9107, False)):
        r = call("GET", "/foray/procurement/stats/summary", token=tok(uid), params={"startDate": START, "endDate": END})
        if want:
            R.expect_ok("G9 %d 统计只读 -> 200" % uid, r, "G9")
        else:
            R.expect_forbidden("G9 %d 统计 -> 403" % uid, r, "G9")
    # ledger/refund/reconcile reads
    for uid, want in ((9105, True), (9104, True), (9102, False), (9106, False)):
        r = call("GET", "/foray/procurement/ledger/page", token=tok(uid), params={"pageNo": 1, "pageSize": 5})
        if want:
            R.expect_ok("G9 %d 流水只读 -> 200" % uid, r, "G9")
        else:
            R.expect_forbidden("G9 %d 流水 -> 403" % uid, r, "G9")
    # cancellation only finance+25748
    purchase_id = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_ctx[0]))
    r = call("POST", "/foray/procurement/purchase/cancel", token=tok(9105), body={"purchaseId": purchase_id, "reason": "QA7 负例"}, idem=idem("g9-9105-cancel"))
    R.expect_forbidden("G9 9105 采购取消 -> 403", r, "G9")
    # 9103 advance self-only: page 200 (empty/self), export 403
    rp = call("GET", "/foray/procurement/advance/page", token=tok(9103), params={"pageNo": 1, "pageSize": 10})
    R.check("G9 9103 advance/page 仅本人 200（非403）", R.ok(rp), "http=%s code=%s msg=%s" % (rp.get("http"), rp.get("code"), rp.get("msg")), "G9")
    r = call("GET", "/foray/procurement/advance/export", token=tok(9103), params={"startDate": START, "endDate": END})
    R.expect_forbidden("G9 9103 advance/export -> 403", r, "G9")
    # 9103 cannot see team funds: only own rows (9103 has no fund data here -> empty)
    rows = ((rp.get("data") or {}).get("list") if R.ok(rp) else None)
    own_only = rows is not None and all(str(x.get("payerUserId")) == "9103" for x in rows)
    R.check("G9 9103 无团队资金数据（page 仅本人，行集为空或仅 9103）",
            R.ok(rp) and (rows == [] or own_only), "rows=%s" % (rows,), "G9")
    # 9106 handler: can see own-handled repayment (created in G1/G2?) Not essential.
    # 9105 + 25730/25753 temp role must not gain finance write.
    add_temp_menu(25702, 25730)
    add_temp_menu(25702, 25753)
    r = register(app_id, 100, 9101, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": 9101, "amount": "100.00"}],
                 as_user=9105, idem_tag="g9-9105-temp-reg", expect_ok=False)
    R.expect_forbidden("G9 9105+25730 登记 -> 403（单项写码不成财务）", r, "G9")
    r = call("POST", "/foray/procurement/purchaser/designation", token=tok(9105), body={"applicationId": app_id, "purchaserUserId": PAYER_D}, idem=idem("g9-9105-temp-designate"))
    R.expect_forbidden("G9 9105+25753 指定采购人 -> 403（非 realFinance）", r, "G9")
    remove_temp_menu(25702, 25730)
    remove_temp_menu(25702, 25753)
    # 9106 + 25730 (no 25753) register/designate 403; +25753 still designate 403
    add_temp_menu(25703, 25730)
    r = register(app_id, 100, 9101, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": 9101, "amount": "100.00"}],
                 as_user=9106, idem_tag="g9-9106-temp-reg", expect_ok=False)
    R.expect_forbidden("G9 9106+25730 登记 -> 403", r, "G9")
    r = call("POST", "/foray/procurement/purchaser/designation", token=tok(9106), body={"applicationId": app_id, "purchaserUserId": PAYER_D}, idem=idem("g9-9106-temp-designate"))
    R.expect_forbidden("G9 9106+25730 指定采购人 -> 403", r, "G9")
    add_temp_menu(25703, 25753)
    r = call("POST", "/foray/procurement/purchaser/designation", token=tok(9106), body={"applicationId": app_id, "purchaserUserId": PAYER_D}, idem=idem("g9-9106-temp-designate2"))
    R.expect_forbidden("G9 9106+25730+25753 指定采购人 -> 403", r, "G9")
    remove_temp_menu(25703, 25730)
    remove_temp_menu(25703, 25753)
    # 9106 + 25750/25751 must still 403 on receivable return confirm/void (Captain correction)
    # No return is seeded: both endpoints must reject before looking up this placeholder.
    add_temp_menu(25703, 25750)
    add_temp_menu(25703, 25751)
    for path, label, tag in (("/foray/procurement/receivable/return/confirm", "确认", "g9-9106-confirm"), ("/foray/procurement/receivable/return/void", "作废", "g9-9106-void")):
        r = call("POST", path, token=tok(9106), body={"returnId": 1, "reason": "QA7 负例"}, idem=idem(tag))
        R.expect_forbidden("G9 9106+25750/25751 应退返还%s -> 403" % label, r, "G9")
    remove_temp_menu(25703, 25750)
    remove_temp_menu(25703, 25751)
    # anonymous
    r = call("GET", "/foray/procurement/stats/summary", params={"startDate": START, "endDate": END})
    R.check("G9 匿名统计 -> 401", r.get("http") == 401 or r.get("code") == 401, "http=%s code=%s" % (r.get("http"), r.get("code")), "G9")


# G9 borrows product menu permissions without ever mutating product seed roles.
# Each product role owner gets a dedicated QA-only temp role; the product role rows
# stay read-only, so an abnormal exit/crash cannot over-grant a product role.
# 25702 (9105) -> 9166, 25703 (9106) -> 9167.  prepare_fixture cleanup removes 9166/9167.
TEMP_GRANT_ROLE = {25702: (9105, 9166), 25703: (9106, 9167)}


def _ensure_temp_grant_role(user_id, temp_role):
    sql("INSERT INTO system_role(id,name,code,sort,data_scope,data_scope_dept_ids,status,type,creator,tenant_id) "
        "SELECT %d,'QA7临时授权角色','qa7_temp_grant_%d',1,1,'',0,2,'qa',1 FROM DUAL "
        "WHERE NOT EXISTS (SELECT 1 FROM system_role WHERE id=%d);" % (temp_role, temp_role, temp_role))
    sql("INSERT INTO system_user_role(user_id,role_id,creator,tenant_id) "
        "SELECT %d,%d,'qa',1 FROM DUAL WHERE NOT EXISTS "
        "(SELECT 1 FROM system_user_role WHERE user_id=%d AND role_id=%d AND deleted=b'0');" % (user_id, temp_role, user_id, temp_role))


def add_temp_menu(role_id, menu_id):
    user_id, temp_role = TEMP_GRANT_ROLE[role_id]
    _ensure_temp_grant_role(user_id, temp_role)
    sql("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) "
        "SELECT %d,%d,'qa',1 FROM DUAL WHERE NOT EXISTS "
        "(SELECT 1 FROM system_role_menu WHERE role_id=%d AND menu_id=%d AND deleted=b'0');" % (temp_role, menu_id, temp_role, menu_id))
    redis_evict_qa_permission_caches(user_ids=[user_id], role_ids=[temp_role], menu_ids=[menu_id])


def remove_temp_menu(role_id, menu_id):
    user_id, temp_role = TEMP_GRANT_ROLE[role_id]
    sql("DELETE FROM system_role_menu WHERE role_id=%d AND menu_id=%d;" % (temp_role, menu_id))
    redis_evict_qa_permission_caches(user_ids=[user_id], role_ids=[temp_role], menu_ids=[menu_id])


def cleanup_temp_grant_roles():
    """Fail-safe: remove QA-only temp roles even after an exception/aborted G9."""
    menu_ids = [25730, 25753, 25750, 25751]
    for role_id, (user_id, temp_role) in TEMP_GRANT_ROLE.items():
        for q in ("DELETE FROM system_user_role WHERE user_id=%d AND role_id=%d;" % (user_id, temp_role),
                  "DELETE FROM system_role_menu WHERE role_id=%d;" % temp_role,
                  "DELETE FROM system_role WHERE id=%d;" % temp_role):
            try:
                sql(q)
            except Exception:
                pass
        try:
            redis_evict_qa_permission_caches(user_ids=[user_id], role_ids=[temp_role], menu_ids=menu_ids)
        except Exception:
            pass


def test_g10():
    print("== G10 金额精度 ==", flush=True)
    app_id = new_app("0.03", "g10")
    r = register(app_id, "0.03", APP, "PERSONAL", [
        {"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": "0.01"},
        {"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": "0.01"},
        {"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": "0.01"},
    ], as_user=APP, idem_tag="g10-reg", label="G10")
    R.expect_ok("G10 0.01+0.01+0.01=0.03 登记成功", r, "G10")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    pays = payments_of(pid)
    R.check("G10 三笔各 0.01 合计 0.03", len(pays) == 3 and near(sum(p["amount"] for p in pays), 0.03, 0.0001), pays, "G10")
    # 3-decimal / zero / negative rejection
    app2 = new_app(10, "g10b")
    for bad, label in (("0.001", "三位小数"), ("0.00", "零金额"), ("-1.00", "负数")):
        r = register(app2, bad, APP, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": bad}],
                     as_user=APP, idem_tag="g10-bad-%s" % label, expect_ok=False)
        R.check("G10 %s 采购金额被拒" % label, not R.ok(r), "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "G10")



def test_g11_issue7_two_purchases():
    print("== G11 Issue7 一单两次购入共1380：甲800/乙380/公款200 + 归还300确认 ==", flush=True)
    base = summary()
    app_id = new_app(2000, "g11")
    payer_a, payer_b = 9107, 9105  # 本组之前未被财务用例占用，便于核对个人绝对值
    r1 = register(app_id, 800, APP, "PERSONAL", [
        {"sourceType": "PERSONAL", "payerUserId": payer_a, "amount": "500.00", "paidAt": dstr(TODAY) + " 10:00:00"},
        {"sourceType": "PERSONAL", "payerUserId": payer_b, "amount": "300.00", "paidAt": dstr(TODAY) + " 10:05:00"},
    ], as_user=APP, idem_tag="g11-reg1", label="G11-1")
    R.expect_ok("G11 第一次购入 800（甲 500 + 乙 300）", r1, "G11")
    r2 = register(app_id, 580, APP, "MIXED", [
        {"sourceType": "PERSONAL", "payerUserId": payer_a, "amount": "300.00", "paidAt": dstr(TODAY) + " 11:00:00"},
        {"sourceType": "PERSONAL", "payerUserId": payer_b, "amount": "80.00", "paidAt": dstr(TODAY) + " 11:05:00"},
        {"sourceType": "PUBLIC", "amount": "200.00", "paidAt": dstr(TODAY) + " 11:10:00"},
    ], as_user=APP, idem_tag="g11-reg2", label="G11-2")
    R.expect_ok("G11 第二次购入 580（甲 300 + 乙 80 + 公款 200）", r2, "G11")
    pids = [int(x[0]) for x in dbvals("SELECT id FROM foray_procurement_purchase WHERE application_id=%d AND deleted=0 ORDER BY id" % app_id)]
    pays = [p for pid in pids for p in payments_of(pid)]
    a_total = sum(p["amount"] for p in pays if p["payer"] == payer_a)
    b_total = sum(p["amount"] for p in pays if p["payer"] == payer_b)
    public_total = sum(p["amount"] for p in pays if p["sourceType"] == "PUBLIC")
    R.check("G11 一单两次购入共 1380：甲 800 / 乙 380 / 公款 200（5 条支付）",
            len(pids) == 2 and len(pays) == 5 and near(sum(p["amount"] for p in pays), 1380)
            and near(a_total, 800) and near(b_total, 380) and near(public_total, 200),
            {"purchases": pids, "payments": pays}, "G11")
    s1 = summary()
    d1 = delta(base, s1, ["purchasePaidTotal", "netSpendTotal", "personalPaidTotal", "personalNetAdvanceTotal",
                          "publicNetSpendTotal", "teamOutstandingTotal", "pendingConfirmTotal", "confirmedReturnedTotal"])
    R.check("G11 统计 delta 净支出 1380 / 个人合计 1180 / 公款 200 / 全队未结 1180",
            near(d1["purchasePaidTotal"], 1380) and near(d1["netSpendTotal"], 1380)
            and near(d1["personalPaidTotal"], 1180) and near(d1["personalNetAdvanceTotal"], 1180)
            and near(d1["publicNetSpendTotal"], 200) and near(d1["teamOutstandingTotal"], 1180),
            d1, "G11")
    pa = sorted([p for p in pays if p["payer"] == payer_a], key=lambda p: p["id"])
    rr300 = repayment_create(payer_a, 300, [(pa[0]["id"], 300)], idem_tag="g11-rep300")
    rid300 = repayment_id_of(rr300)
    R.expect_ok("G11 甲登记归还 300", rr300, "G11")
    ms_before = my_summary(payer_a)
    R.check("G11 归还 300 未确认：甲未结 800 / 待确认 300 / 可再登记 500 / 净垫付 800",
            near(as_num(ms_before.get("pendingReturnAmount")), 800)
            and near(as_num(ms_before.get("pendingConfirmAmount")), 300)
            and near(as_num(ms_before.get("pendingReturnAmount")) - as_num(ms_before.get("pendingConfirmAmount")), 500)
            and near(as_num(ms_before.get("netAdvance")), 800), ms_before, "G11")
    s2 = summary()
    d2 = delta(base, s2, ["teamOutstandingTotal", "pendingConfirmTotal", "confirmedReturnedTotal"])
    R.check("G11 确认前全队未结仍 1180 / 待确认 300 / 已确认 0",
            near(d2["teamOutstandingTotal"], 1180) and near(d2["pendingConfirmTotal"], 300)
            and near(d2["confirmedReturnedTotal"], 0), d2, "G11")
    rr500 = repayment_create(payer_a, 500, [(pa[0]["id"], 200), (pa[1]["id"], 300)], idem_tag="g11-rep500")
    R.expect_ok("G11 甲 300 待确认时可再登记 500（占用可登记额边界）", rr500, "G11")
    cr = confirm(rid300, payer_a, idem_tag="g11-confirm300")
    R.expect_ok("G11 甲确认 300 到账", cr, "G11")
    ms_after = my_summary(payer_a)
    ms_b = my_summary(payer_b)
    R.check("G11 确认后甲未结 500 / 待确认 500 / 已确认 300；乙未结 380",
            near(as_num(ms_after.get("pendingReturnAmount")), 500)
            and near(as_num(ms_after.get("pendingConfirmAmount")), 500)
            and near(as_num(ms_after.get("confirmedReturnedAmount")), 300)
            and near(as_num(ms_b.get("pendingReturnAmount")), 380),
            {"a": ms_after, "b": ms_b}, "G11")
    s3 = summary()
    d3 = delta(base, s3, ["purchasePaidTotal", "netSpendTotal", "personalPaidTotal", "teamOutstandingTotal",
                          "confirmedReturnedTotal", "pendingConfirmTotal"])
    R.check("G11 确认后全队未结 880（甲 500 + 乙 380）/ 已确认 300 / 待确认 500",
            near(d3["teamOutstandingTotal"], 880) and near(d3["confirmedReturnedTotal"], 300)
            and near(d3["pendingConfirmTotal"], 500) and near(d3["purchasePaidTotal"], 1380)
            and near(d3["netSpendTotal"], 1380) and near(d3["personalPaidTotal"], 1180),
            d3, "G11")


def test_misc(app_ctx):
    print("== X 归集：旧端点停用/附件/通知/对账 ==", flush=True)
    # old purchase endpoint must be 404 or 403
    r = call("POST", "/foray/procurement/application/purchase", token=tok(FIN), body={"id": app_ctx[0]})
    R.check("X 旧 application/purchase 停用 (404/403)", r.get("http") in (403, 404) or r.get("code") in (403, 404),
            "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "X")
    # reconcile check should be ok after our clean groups (G4 receivable is legitimate; no conflict)
    r = call("GET", "/foray/procurement/reconcile/check", token=tok(FIN), params={"applicationId": app_ctx[0]})
    if R.ok(r):
        d = r.get("data") or {}
        R.check("X 对账 check ok=true 且 violations 空", d.get("ok") is True and not (d.get("violations") or []), d, "X")
    else:
        R.check("X 对账 check 可调用", False, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), "X")
    # notification: repayment create -> exactly 1 for payer; replay no duplicate
    app_id = new_app(100, "x-notify")
    r = register(app_id, 100, APP, "PERSONAL", [{"sourceType": "PERSONAL", "payerUserId": APP, "amount": "100.00"}],
                 as_user=APP, idem_tag="x-reg", label="X")
    R.expect_ok("X 通知夹具登记 100", r, "X")
    pid = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % app_id))
    p = payments_of(pid)[0]["id"]
    rr = repayment_create(APP, 10, [(p, 10)], idem_tag="x-rep")
    rid = repayment_id_of(rr)
    R.expect_ok("X 归还登记 10 (发通知)", rr, "X")
    rr2 = repayment_create(APP, 10, [(p, 10)], idem_tag="x-rep")
    R.expect_ok("X 归还同键重放", rr2, "X")
    n = int(one("SELECT COUNT(*) FROM system_notify_message WHERE user_id=%d AND business_type='FINANCE_REPAYMENT' AND business_id='%s' AND deleted=0" % (APP, rid)))
    R.check("X 通知仅 1 条给 payer（重放不重发）", n == 1, "count=%d rid=%s" % (n, rid), "X")
    # 9108 sees no such notification for 9101
    n2 = int(one("SELECT COUNT(*) FROM system_notify_message WHERE user_id=%d AND business_type='FINANCE_REPAYMENT' AND business_id='%s' AND deleted=0" % (9102, rid)))
    R.check("X 无关用户无该通知", n2 == 0, "count=%d" % n2, "X")
    # attachment upload/download: small synthetic PDF by 9104
    app_pdf = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\nQA7 synthetic\n"
    r = call("POST", "/foray/procurement/attachment/upload", token=tok(FIN),
             body={"applicationId": app_id, "bizType": "PURCHASE"},
             files={"file": ("qa7-proof.pdf", app_pdf, "application/pdf")}, idem=idem("x-upload"))
    R.expect_ok("X 附件上传合成 PDF (25746)", r, "X")
    file_id = (r.get("data") or {}).get("fileId") if isinstance(r.get("data"), dict) else None
    if file_id:
        d = call("GET", "/foray/procurement/attachment/download", token=tok(FIN), params={"id": file_id})
        R.check("X 附件下载返回合成内容", d.get("http") == 200 and (d.get("raw") or b"").startswith(b"%PDF"), "http=%s bytes=%s" % (d.get("http"), len(d.get("raw") or b"")), "X")
        d2 = call("GET", "/foray/procurement/attachment/download", token=tok(9102), params={"id": file_id})
        R.expect_forbidden("X 无关用户下载他人采购凭证 -> 403", d2, "X")


def main():
    try:
        app_ctx = test_g1_g3()
        test_g4()
        test_g5()
        test_g5b()
        test_g5c()
        test_g6()
        test_g7()
        test_g8()
        test_g9_roles(app_ctx)
        test_g10()
        test_g11_issue7_two_purchases()
        test_misc(app_ctx)
    except Exception as e:
        R.check("SUITE 未捕获异常", False, "%s: %s | %s" % (type(e).__name__, e, traceback.format_exc()[-1200:]), "infra")
    finally:
        cleanup_temp_grant_roles()
    sys.exit(1 if R.summary() else 0)


if __name__ == "__main__":
    main()
