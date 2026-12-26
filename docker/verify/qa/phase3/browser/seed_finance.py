#!/usr/bin/env python3
"""Synthetic finance fixtures for the phase3 browser entry flows.

Runs after the API suites and before the browser. Uses only real APIs (login,
create/submit/BPM approve, purchase register) so status/permissions/ledger are
the same as production flows; never writes permission seeds or clears caches.

Creates:
  * one approved (businessStatus=3) application with enough approved budget for
    two 1380 registrations (for the purchase registration + second-entry flow);
  * one approved application already registered with a mixed payment
    (personal 800 + personal 380 + public 200 = 1380) so the finance tab has a
    real outstanding row for the repayment form flow.

The ids/application numbers are written into phase3/fixture-meta.json for the
browser script.
"""
import json
import os
import sys
from datetime import timedelta

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from qa_api import (EVIDENCE, TOKENS, TODAY, call, create_and_approve_application, dbvals, dstr, idem, one)

APP = 9101
APPROVER = 9103
FIN = 9104
PAYER_A = 9101
PAYER_B = 9102
PAYER_C = 9108


def post(path, user, body, tag):
    r = call("POST", path, token=TOKENS.get(user), body=body, idem=idem(tag))
    if r.get("http") not in (200, 201) or r.get("code") != 0:
        raise RuntimeError("POST %s failed: http=%s code=%s msg=%s" %
                           (path, r.get("http"), r.get("code"), r.get("msg")))
    return r


def app_meta(app_id):
    no = one("SELECT application_no FROM foray_procurement_application WHERE id=%d" % app_id)
    return {"id": app_id, "applicationNo": no or ""}


def main():
    # Two 1380 registrations on the same approved 3000 budget.
    approved_id = create_and_approve_application(APP, APPROVER, "browser-oa25", 3000)
    approved = app_meta(approved_id)

    # Existing mixed payment row for finance tab repayment entry. Backdate it so
    # it lands on the first finance page (advance/page sorts asc by paidAt/id).
    old_day = TODAY - timedelta(days=400)
    paid_id = create_and_approve_application(APP, APPROVER, "browser-repay", 1380)
    paid = app_meta(paid_id)
    body = {
        "applicationId": paid_id,
        "actualAmount": "1380.00",
        "purchaserUserId": APP,
        "purchaseDate": dstr(old_day),
        "payMethod": "MIXED",
        "payments": [
            {"sourceType": "PERSONAL", "payerUserId": PAYER_A, "amount": "800.00",
             "paidAt": dstr(old_day) + " 09:10:00"},
            {"sourceType": "PERSONAL", "payerUserId": PAYER_B, "amount": "380.00",
             "paidAt": dstr(old_day) + " 09:20:00"},
            {"sourceType": "PUBLIC", "amount": "200.00", "paidAt": dstr(old_day) + " 09:30:00"},
        ],
        "remark": "QA7 OA25 browser entry fixture (synthetic)",
    }
    post("/foray/procurement/purchase/register", FIN, body, "browser-pay-reg")

    purchase_id = int(one("SELECT id FROM foray_procurement_purchase WHERE application_id=%d ORDER BY id DESC LIMIT 1" % paid_id))
    purchase_no = one("SELECT purchase_no FROM foray_procurement_purchase WHERE id=%d" % purchase_id) or ""
    payments = dbvals("SELECT id, source_type, payer_user_id, amount FROM foray_procurement_payment WHERE purchase_id=%d ORDER BY id" % purchase_id)
    payer_names = {str(int(r[0])): r[1] for r in dbvals("SELECT id, nickname FROM system_users WHERE id IN (%d,%d)" % (PAYER_A, PAYER_B)) if len(r) >= 2}

    meta_path = os.path.join(EVIDENCE, "fixture-meta.json")
    try:
        with open(meta_path, encoding="utf-8") as f:
            meta = json.load(f)
    except Exception:
        meta = {}
    meta["browserFinance"] = {
        "approved": approved,
        "approvedBudget": "3000.00",
        "paid": paid,
        "purchaseId": purchase_id,
        "purchaseNo": purchase_no,
        "payerNames": payer_names,
        "payments": [{"id": int(r[0]), "sourceType": r[1],
                      "payerUserId": None if r[2] in ("NULL", "", None) else int(r[2]), "amount": r[3]}
                     for r in payments if len(r) >= 4],
        "expectedNetAdvance": "1180.00",
        "mixedPayments": {
            "actualAmount": "1380.00",
            "personalA": "800.00", "personalB": "380.00", "public": "200.00",
            "payerA": PAYER_A, "payerB": PAYER_B,
        },
    }
    with open(meta_path, "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=2)
    print("[browser-fixture] approved=%s appNo=%s paid=%s appNo=%s payments=%d meta=%s" %
          (approved_id, approved["applicationNo"], paid_id, paid["applicationNo"], len(payments), meta_path))


if __name__ == "__main__":
    main()
