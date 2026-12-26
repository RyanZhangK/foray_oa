#!/usr/bin/env python3
"""AUD-02 permission-cache causality QA (isolated QA stack only).

Proves the fixture/cache contract without waiting or global cache flushes:
  C1 cold      : targeted eviction -> qa9101 heatmap + procurement page 200;
                 no-permission probe qa9113 stays 403; member qa9102 gets the
                 legitimate procurement page 200 (role 25704 has query) and
                 heatmap 200 (no permission widening to qa9113).
  C2 hot-cause : warm 9112 /heatmap/user 200 (populates non-empty
                 menu_role_ids:3043); remove 3043 from role 9161 in DB WITHOUT
                 eviction -> stale warm cache still allows 200; targeted
                 eviction of QA cache keys -> same request 403 (cache proven as
                 the cause); fixture re-run restores DB and evicts -> 200.
  C3 repeat    : fixture run consecutively twice and reordered after warm calls;
                 both remain 200 (idempotent, no stale cache).
  C4 denial    : no-permission qa9113 still 403 after every fixture run; qa9102
                 keeps its legitimate 200s (no permission widening).

No FLUSHDB/FLUSHALL; only QA ids 9100-9199 / 9151-9167 / depts 7101-7102.
"""
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from qa_api import (Results, TOKENS, TODAY, call, redis_evict_qa_permission_caches, sql,
                    week_monday)

USER_IDS = list(range(9101, 9114))
ROLE_IDS = list(range(9151, 9165))
MENU_IDS = [3011, 3040, 3043, 179, 180, 25702, 25703, 25704, 25706, 25707]
DEPT_IDS = [7101, 7102]
HEATMAP = "/foray/attendance/heatmap/my"
HEATMAP_USER = "/foray/attendance/heatmap/user"
PAGE = "/foray/procurement/application/page"
PAGE_PARAMS = {"pageNo": 1, "pageSize": 1}
HEAT_PARAMS = {"startDate": str(TODAY.replace(day=1)), "endDate": str(TODAY)}
HEAT_USER_PARAMS = dict(HEAT_PARAMS, userId=9107)


def run_fixture():
    p = subprocess.run([sys.executable, os.path.join(HERE, "prepare_fixture.py")],
                       capture_output=True, text=True)
    if p.returncode != 0:
        raise RuntimeError("prepare_fixture failed rc=%s: %s" % (p.returncode, (p.stderr or p.stdout)[-1200:]))
    return p.stdout


def evict():
    return redis_evict_qa_permission_caches(user_ids=USER_IDS, role_ids=ROLE_IDS,
                                            menu_ids=MENU_IDS, dept_ids=DEPT_IDS)


def api(token, path, params):
    return call("GET", path, token=token, params=params)


def main():
    res = Results("auth")
    stage = "C1"
    ok = True
    try:
        t1 = TOKENS.login(9101)
        t2 = TOKENS.login(9102)
        t3 = TOKENS.login(9113)
        t11 = TOKENS.login(9112)

        # C1 cold cache: evict QA keys first, then permissions must come from DB.
        stage = "C1"
        ev = evict()
        res.check("C1 精确失效 QA 权限缓存（未全局清空，哨兵保留）", ev["guardIntact"],
                  "deleted=%d families=%s" % (ev["deleted"], {k: len(v) for k, v in ev["families"].items()}),
                  group="C1")
        r = api(t1, HEATMAP, HEAT_PARAMS)
        res.check("C1 冷缓存 qa9101 热力图 200", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C1")
        r = api(t1, PAGE, PAGE_PARAMS)
        res.check("C1 冷缓存 qa9101 采购分页 200", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C1")
        res.expect_forbidden("C1 反例 qa9113 热力图 403", api(t3, HEATMAP, HEAT_PARAMS), group="C1")
        res.expect_forbidden("C1 反例 qa9113 采购分页 403", api(t3, PAGE, PAGE_PARAMS), group="C1")
        res.expect_ok("C1 普通成员 qa9102 采购分页 200（角色 25704 自带 query 权限）", api(t2, PAGE, PAGE_PARAMS), group="C1")

        # C2 hot causal: prove the product's Redis permission cache (3043 team-query)
        # is the cause. L1/Guava caches the 3040 endpoint permission for 1 minute, so
        # we never revoke 3040; the decision is driven by 3043 membership on role
        # 9161 for user 9112. 9161 is ALL-scope; 9107 is in the same dept/tenant.
        # Warm first: a 200 call populates menu_role_ids:3043 with a non-empty set
        # (empty role results are not cached by the product). Revoking the DB row
        # without eviction must therefore keep allowing 200; only precise eviction
        # makes the revoked permission take effect (403).
        stage = "C2"
        r = api(t11, HEATMAP_USER, HEAT_USER_PARAMS)
        res.check("C2 预热：9112 查看 9107 热力图 200（填充 3043 角色缓存）",
                  r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")
        sql("DELETE FROM system_role_menu WHERE role_id=9161 AND menu_id=3043 AND tenant_id=1;")
        r = api(t11, HEATMAP_USER, HEAT_USER_PARAMS)
        res.check("C2 热缓存因果：DB 撤销 3043 但不失效缓存仍 200（旧授权滞留）",
                  r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")
        evict()
        r = api(t11, HEATMAP_USER, HEAT_USER_PARAMS)
        res.check("C2 精确失效后缺 3043 授权：9112 查看 9107 热力图 403（未放宽团队查看）",
                  r.get("http") == 403 or r.get("code") == 403,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")
        # Real fixture (SQL seed + targeted eviction) must repair the warm cache.
        run_fixture()
        r = api(t11, HEATMAP_USER, HEAT_USER_PARAMS)
        res.check("C2 fixture 精确失效后 9112 查看 9107 热力图 200", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")
        r = api(t1, HEATMAP, HEAT_PARAMS)
        res.check("C2 fixture 精确失效后 qa9101 热力图 200", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")
        r = api(t1, PAGE, PAGE_PARAMS)
        res.check("C2 fixture 精确失效后 qa9101 采购分页 200（25704 自带 query 权限）", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C2")

        # C3 consecutive + reordered: warm calls before/after repeated fixture runs.
        stage = "C3"
        for i in (1, 2):
            r = api(t1, HEATMAP, HEAT_PARAMS)  # warm the cache before the fixture
            res.check("C3 第%d轮预热调用 qa9101 热力图 200" % i,
                      r.get("http") == 200 and r.get("code") == 0, "http=%s code=%s" % (r.get("http"), r.get("code")),
                      group="C3")
            run_fixture()
            r = api(t1, PAGE, PAGE_PARAMS)
            res.check("C3 第%d轮再跑 fixture 后采购分页 200" % i,
                      r.get("http") == 200 and r.get("code") == 0, "http=%s code=%s" % (r.get("http"), r.get("code")),
                      group="C3")
        run_fixture()
        r = api(t1, HEATMAP, HEAT_PARAMS)
        res.check("C3 连续 fixture 后热力图 200", r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s" % (r.get("http"), r.get("code")), group="C3")

        # C4 denial counterexamples after all fixture runs (no permission widening).
        stage = "C4"
        r = api(t3, HEATMAP, HEAT_PARAMS)
        res.check("C4 连续运行后 qa9113 热力图仍 403", r.get("http") == 403 or r.get("code") == 403,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C4")
        r = api(t2, PAGE, PAGE_PARAMS)
        res.check("C4 连续运行后 qa9102 采购分页仍 200（角色 25704 合法）",
                  r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C4")
        r = api(t2, HEATMAP, HEAT_PARAMS)
        res.check("C4 普通成员 qa9102 热力图 200（未放宽到无权用户）",
                  r.get("http") == 200 and r.get("code") == 0,
                  "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group="C4")
        personal_requests = "/foray/attendance/request/my-page"
        res.expect_ok("C4 本人成员 qa9102 可读本人假勤申请（3011）", api(t2, personal_requests, PAGE_PARAMS), group="C4")
        res.expect_forbidden("C4 无权限 qa9113 假勤申请仍 403", api(t3, personal_requests, PAGE_PARAMS), group="C4")
    except Exception as e:  # noqa: BLE001 - report and restore fixture state
        ok = False
        try:
            res.check("auth-cache 流程异常（%s）" % stage, False, "%s: %s" % (type(e).__name__, e), group=stage)
        except Exception:
            pass
        try:
            run_fixture()
        except Exception as restore_err:  # noqa: BLE001
            print("restore fixture failed: %s" % restore_err, file=sys.stderr)
    failed = res.summary()
    return 0 if (ok and failed == 0) else 1


if __name__ == "__main__":
    raise SystemExit(main())
