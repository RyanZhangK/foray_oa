"""QA API/DB helper for isolated CI verification.

Environment (provided by docker/verify/qa/run.sh after sourcing .env.qa):
  QA_API_BASE or FORAY_API_URL + optional /admin-api
  FORAY_SERVER_PORT, FORAY_MYSQL_PORT, FORAY_DB_NAME, MYSQL_ROOT_PASSWORD
  PROJECT / COMPOSE_PROJECT_NAME, ENV_FILE
  EVIDENCE_DIR or QA_EVIDENCE_DIR

No credentials or tokens are written to evidence files.
"""
from pathlib import Path
import sys
import json, os, shutil, subprocess, urllib.request, urllib.parse, urllib.error
from datetime import date, datetime, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))

# Flowable 8.0.0 实测：ACT_RU_TASK.STATE_ / ACT_HI_TASKINST.STATE_ 的待办状态为小写 created。
# 任务归属用 ACT_RU_TASK.ASSIGNEE_ + ACT_RU_TASK.ID_（与 todo-page 返回的 id/pid 联查）证明，
# 不依赖 todo-page 当前未填充的 assigneeUser 展示字段。
TASK_STATE_CREATED = "created"

def err_brief(e, limit=300):
    """Exception summary safe for logs: never repr() a bytes-bearing error.

    UnicodeDecodeError's repr includes the whole offending buffer; only its
    offset/end/reason are diagnostic (and must not leak a mysqldump body).
    """
    if isinstance(e, UnicodeDecodeError):
        return "UnicodeDecodeError(start=%s,end=%s,reason=%s)" % (e.start, e.end, e.reason)
    msg = str(e).replace("\r", " ").replace("\n", " ")
    if len(msg) > limit:
        msg = msg[:limit] + "...(truncated)"
    return "%s: %s" % (type(e).__name__, msg)

def _api_base():
    b = os.environ.get("QA_API_BASE")
    if b:
        return b.rstrip("/")
    host = os.environ.get("FORAY_API_URL") or ("http://127.0.0.1:%s" % os.environ.get("FORAY_SERVER_PORT", "48080"))
    b = host.rstrip("/")
    if not b.endswith("/admin-api"):
        b += "/admin-api"
    return b

BASE = _api_base()
# Import is safe for synthetic tests; only real I/O requires the hosted proof.
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from attachment_db import QARedirectRejected, qa_urlopen, require_qa_targets

DB_HOST = os.environ.get("QA_DB_HOST", "127.0.0.1")
DB_PORT = os.environ.get("QA_DB_PORT") or os.environ.get("FORAY_MYSQL_PORT", "3307")
DB_NAME = os.environ.get("FORAY_DB_NAME") or os.environ.get("QA_DB_NAME", "foray_oa")
DB_USER = os.environ.get("QA_DB_USER", "root")
DB_PASS = os.environ.get("MYSQL_ROOT_PASSWORD") or os.environ.get("QA_DB_PASSWORD") or ""
os.environ["QA_DB_HOST"] = DB_HOST


def _require_loopback_url(label, url):
    try:
        parsed = urllib.parse.urlparse(url)
        ok = (parsed.scheme in ("http", "https")
              and (parsed.hostname or "").lower() in ("127.0.0.1", "localhost", "::1"))
    except Exception:
        ok = False
    if not ok:
        raise SystemExit("FATAL: QA %s 必须是本机回环 HTTP(S) 地址" % label)


def _require_loopback_host(label, host):
    if str(host).lower() not in ("127.0.0.1", "localhost", "::1"):
        raise SystemExit("FATAL: QA %s 必须是本机回环地址" % label)


_require_loopback_url("QA_API_BASE", BASE)
_require_loopback_host("QA_DB_HOST", DB_HOST)
EVIDENCE = os.environ.get("QA_EVIDENCE_DIR") or os.environ.get("EVIDENCE_DIR") or os.path.join(HERE, "evidence")
os.makedirs(EVIDENCE, exist_ok=True)

# Anchor all fixtures/tests to the execution week. Deterministic within a run,
# independent of the calendar day the pipeline happens to run on.
TODAY = date.today()
W = TODAY - timedelta(days=TODAY.weekday())
F = W + timedelta(days=56)          # shared/private schedule window; future month
F2 = F + timedelta(days=31)
HIST_BASE = W - timedelta(days=720) # 1000 history rows: HIST_BASE .. ~W-30
SEASON = "2027"

def dstr(d):
    return d.strftime("%Y-%m-%d")

def ds(d, t="00:00:00"):
    return "%s %s" % (d.strftime("%Y-%m-%d"), t)

def date_map():
    """Map the fixed fixture dates used by t5 regression scripts to this week."""
    return {
        "2025-01-01": dstr(W - timedelta(days=800)),
        "2025-01-06": dstr(HIST_BASE),
        "2026-10-17": dstr(W - timedelta(days=30)),
        "2026-11-16": dstr(W - timedelta(days=28)),
        "2026-11-30": dstr(W - timedelta(days=14)),
        "2026-12-01": dstr(W - timedelta(days=13)),
        "2026-12-02": dstr(W - timedelta(days=12)),
        "2026-12-03": dstr(W - timedelta(days=11)),
        "2026-12-07": dstr(W - timedelta(days=7)),
        "2026-12-09": dstr(W - timedelta(days=5)),
        "2026-12-13": dstr(W - timedelta(days=1)),
        "2026-12-14": dstr(W),
        "2026-12-16": dstr(W + timedelta(days=2)),
        "2026-12-19": dstr(W + timedelta(days=5)),
        "2026-12-20": dstr(W + timedelta(days=6)),
        "2026-12-21": dstr(W + timedelta(days=7)),
        "2027-01-01": dstr(F),
        "2027-01-15": dstr(F + timedelta(days=14)),
        "2027-02-01": dstr(F2),
        "2027-02-20": dstr(F2 + timedelta(days=19)),
        "2027-02-21": dstr(F2 + timedelta(days=20)),
        "2027-03-01": dstr(F + timedelta(days=62)),
    }

def _mysql_argv():
    client = os.environ.get("QA_MYSQL_BIN") or "mysql"
    if shutil.which(client):
        argv = [client, "--no-defaults", "--protocol=TCP", "-h", DB_HOST, "-P", str(DB_PORT), "-u", DB_USER,
                "--default-character-set=utf8mb4", "-N", "-B"]
        return argv
    # Fallback: run the client inside the compose MySQL container.
    project = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT")
    env_file = os.environ.get("ENV_FILE")
    if not project:
        raise RuntimeError("mysql client not found and no PROJECT/COMPOSE_PROJECT_NAME for compose fallback")
    argv = ["docker", "compose", "-p", project]
    if env_file:
        argv += ["--env-file", env_file]
    argv += ["exec", "-T", "-e", "MYSQL_PWD", "-e", "MYSQL_TEST_LOGIN_FILE", "mysql", "mysql", "--no-defaults", "--protocol=TCP", "-h", "127.0.0.1", "-P", "3306",
             "-u", DB_USER, "--default-character-set=utf8mb4", "-N", "-B"]
    return argv

_MYSQL = None
def _mysql():
    global _MYSQL
    if _MYSQL is None:
        _MYSQL = _mysql_argv()
    return _MYSQL

def sql(q, db=None):
    require_qa_targets()
    env = dict(os.environ)
    if DB_PASS:
        env["MYSQL_PWD"] = DB_PASS
    else:
        env.pop("MYSQL_PWD", None)
    p = subprocess.run(_mysql() + ["-D", db or DB_NAME], input=q, env=env, capture_output=True, text=True)
    if p.returncode != 0:
        raise RuntimeError("SQL failed: " + q[:300] + "\nstderr=" + p.stderr[-2000:])
    return p.stdout.strip("\n")

def one(q, db=None):
    out = sql(q, db)
    rows = out.split("\n") if out else []
    return rows[0] if rows else None

def dbvals(q, db=None):
    out = sql(q, db)
    return [line.split("\t") for line in out.split("\n")] if out else []

def call(method, path, token=None, params=None, body=None, raw=False, files=None, timeout=60, *, idem=None):
    require_qa_targets()
    url = BASE + path
    if params:
        url += "?" + urllib.parse.urlencode(params, doseq=True)
    data = None
    headers = {"tenant-id": "1"}
    if idem is not None:
        headers["Idempotency-Key"] = idem
    if token:
        headers["Authorization"] = "Bearer " + token
    if body is not None:
        data = json.dumps(body).encode()
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with qa_urlopen(req, timeout=timeout) as r:
            content = r.read()
            status = r.status
    except QARedirectRejected:
        return {"http": 0, "code": -1, "msg": "QA HTTP target/redirect rejected", "data": None, "raw": b"", "json": None}
    except urllib.error.HTTPError as e:
        content = e.read()
        status = e.code
    except Exception as e:
        return {"http": 0, "code": -1, "msg": "EXC:" + str(e), "data": None, "raw": None}
    try:
        parsed = json.loads(content.decode("utf-8"))
    except Exception:
        parsed = None
    if raw:
        return {"http": status, "raw": content, "json": parsed}
    out = {"http": status, "raw": content[:4000] if content else b""}
    if isinstance(parsed, dict):
        out.update(parsed)
        out["http"] = status
    else:
        out.update({"code": -2, "msg": "non-json", "data": parsed})
        out["http"] = status
    return out

TOKENS = {}

def login(username, password="admin123"):
    r = call("POST", "/system/auth/login", body={"username": username, "password": password})
    if r.get("code") == 0:
        TOKENS[username] = r["data"]["accessToken"]
        return r["data"]
    return r

def tok(u):
    key = "admin" if u in (1, "admin", "admin1") else ("qa%d" % u if isinstance(u, int) else u)
    if key not in TOKENS:
        if key == "admin":
            login("admin")
        else:
            login(key)
    return TOKENS[key]

RESULTS = []

def check(name, cond, detail=""):
    RESULTS.append({"name": name, "ok": bool(cond), "detail": str(detail)[:1500]})
    mark = "PASS" if cond else "FAIL"
    print("[%s] %s %s" % (mark, name, ("| " + str(detail)[:400]) if detail else ""))
    return bool(cond)

def ok(r):
    return isinstance(r, dict) and r.get("code") == 0

def save_results(fname):
    path = os.path.join(EVIDENCE, fname)
    json.dump(RESULTS, open(path, "w"), ensure_ascii=False, indent=1)
    npass = sum(1 for x in RESULTS if x["ok"])
    nfail = len(RESULTS) - npass
    print("SUMMARY: %d passed, %d failed" % (npass, nfail))
    return nfail
