#!/usr/bin/env python3
"""Issue 7 phase3 QA shared helper (isolated CI only).

- HTTP calls are restricted to loopback; DB access goes through the QA MySQL
  client (never prints passwords). Evidence never stores tokens/passwords.
- No dependency outside the Python standard library + mysql client.
"""
from pathlib import Path
import sys
import json
import os
import shutil
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

# Import is safe for synthetic tests; only real I/O requires the hosted proof.
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from attachment_db import QARedirectRejected, qa_urlopen, require_qa_targets

DB_HOST = os.environ.get("QA_DB_HOST", "127.0.0.1")
DB_PORT = os.environ.get("QA_DB_PORT") or os.environ.get("FORAY_MYSQL_PORT", "3307")
DB_NAME = os.environ.get("FORAY_DB_NAME") or os.environ.get("QA_DB_NAME", "foray_oa")
DB_USER = os.environ.get("QA_DB_USER", "root")
DB_PASS = os.environ.get("MYSQL_ROOT_PASSWORD") or os.environ.get("QA_DB_PASSWORD") or ""
EVIDENCE = os.environ.get("QA_PHASE3_EVIDENCE") or os.path.join(
    os.environ.get("QA_EVIDENCE_DIR") or os.environ.get("EVIDENCE_DIR") or ".", "phase3")
os.makedirs(EVIDENCE, exist_ok=True)
DEFAULT_PASSWORD = os.environ.get("QA_DEFAULT_PASSWORD") or "admin123"
TODAY = datetime.now(ZoneInfo("Asia/Shanghai")).date()

AUTH_CODE_OK = 0


def _api_base():
    base = os.environ.get("QA_API_BASE")
    if not base:
        host = os.environ.get("FORAY_API_URL") or "http://127.0.0.1:%s" % os.environ.get("FORAY_SERVER_PORT", "48080")
        base = host.rstrip("/")
    base = base.rstrip("/")
    if not base.endswith("/admin-api"):
        base += "/admin-api"
    return base


BASE = _api_base()


def _mysql_argv():
    client = os.environ.get("QA_MYSQL_BIN") or "mysql"
    if shutil.which(client):
        argv = [client, "--no-defaults", "--protocol=TCP", "-h", DB_HOST, "-P", str(DB_PORT), "-u", DB_USER,
                "--default-character-set=utf8mb4", "-N", "-B"]
        return argv
    project = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT")
    env_file = os.environ.get("ENV_FILE")
    if not project:
        raise RuntimeError("mysql client missing and no PROJECT for compose fallback")
    argv = ["docker", "compose", "-p", project]
    if env_file:
        argv += ["--env-file", env_file]
    argv += ["exec", "-T", "-e", "MYSQL_PWD", "-e", "MYSQL_TEST_LOGIN_FILE", "mysql", "mysql", "--no-defaults", "--protocol=TCP", "-h", "127.0.0.1", "-P", "3306", "-u", DB_USER,
             "--default-character-set=utf8mb4", "-N", "-B"]
    return argv


_MYSQL = None


def _mysql():
    global _MYSQL
    if _MYSQL is None:
        _MYSQL = _mysql_argv()
    return _MYSQL


def sql(query, db=None):
    require_qa_targets()
    env = dict(os.environ)
    if DB_PASS:
        env["MYSQL_PWD"] = DB_PASS
    else:
        env.pop("MYSQL_PWD", None)
    p = subprocess.run(_mysql() + ["-D", db or DB_NAME], input=query, env=env,
                       capture_output=True, text=True)
    if p.returncode != 0:
        raise RuntimeError("SQL failed: %s\nstderr=%s" % (query[:300], p.stderr[-1500:]))
    return p.stdout.strip("\n")


def one(query, db=None):
    out = sql(query, db)
    return out.split("\n")[0] if out else None


def dbvals(query, db=None):
    out = sql(query, db)
    return [line.split("\t") for line in out.split("\n")] if out else []


# ---------------------------------------------------------------------------
# Redis permission-cache maintenance (QA isolated cache only).
#
# The fixture writes system_user_role / system_role_menu directly via SQL, which
# bypasses the service-layer @CacheEvict hooks.  We therefore evict only the
# QA-owned cache keys (four cache families x QA ids) after seeding.  Never
# FLUSHDB / FLUSHALL: a sentinel key proves unrelated entries survive.
# Redis is reachable either directly (QA_REDIS_HOST/QA_REDIS_PORT, local stack)
# or through the isolated Compose project (CI: `docker compose exec redis`).
# ---------------------------------------------------------------------------
CACHE_FAMILIES = ("menu_role_ids", "user_role_ids", "role", "dept_children_ids")


def _redis_base(args):
    db = str(os.environ.get("QA_REDIS_DB") or os.environ.get("FORAY_REDIS_DATABASE") or "0")
    password = os.environ.get("QA_REDIS_PASSWORD")
    if password is None:
        password = os.environ.get("FORAY_REDIS_PASSWORD") or ""
    host = os.environ.get("QA_REDIS_HOST")
    if host:
        client = os.environ.get("QA_REDIS_BIN") or "redis-cli"
        if not shutil.which(client):
            raise RuntimeError("QA_REDIS_HOST is set but redis client %r is unavailable" % client)
        argv = [client, "--no-auth-warning", "--raw", "-h", host,
                "-p", str(os.environ.get("QA_REDIS_PORT") or "6379"), "-n", db] + list(args)
        env = dict(os.environ)
        if password:
            env["REDISCLI_AUTH"] = password
        else:
            env.pop("REDISCLI_AUTH", None)
        return argv, env
    project = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT")
    if not project:
        raise RuntimeError("redis client not addressed: set QA_REDIS_HOST/QA_REDIS_PORT or PROJECT for compose fallback")
    env_file = os.environ.get("ENV_FILE")
    # POSIX sh only: Alpine's BusyBox ash treats the Bash-only "${@:3}" as a
    # substring of the joined positional parameters, turning "0 --scan ..." into
    # "-scan ...". Shift the db argument instead so every sh passes the client
    # arguments through unchanged.
    script = ('if [ -n "${FORAY_REDIS_PASSWORD:-}" ]; then export REDISCLI_AUTH="$FORAY_REDIS_PASSWORD"; fi; '
              'db="$1"; shift; exec redis-cli --no-auth-warning --raw -n "$db" "$@"')
    argv = ["docker", "compose", "-p", project]
    if env_file:
        argv += ["--env-file", env_file]
    argv += ["exec", "-T", "redis", "sh", "-c", script, "sh", db] + list(args)
    return argv, dict(os.environ)


def redis_run(*args):
    require_qa_targets()
    argv, env = _redis_base(args)
    p = subprocess.run(argv, capture_output=True, text=True, env=env)
    if p.returncode != 0:
        raise RuntimeError("Redis command %s failed (rc=%s): %s" % (args[0], p.returncode, p.stderr[-800:]))
    return p.stdout.strip("\n")


def redis_scan(pattern):
    out = redis_run("--scan", "--pattern", pattern)
    return [line for line in out.split("\n") if line]


def _cache_key_matches(key, family, ids):
    """Match `<family>[:<segment>...]:<id>[:<segment>...]` without touching other keys.

    Spring Data Redis uses `<cache>:<key>` while the tenant-aware cache manager may
    append `:<tenantId>` to the cache name; depending on the cache family/key
    prefix the tenant segment can appear before or after the id. Only QA-owned ids
    (and the QA-granted menu ids) are accepted, and every segment after the family
    must be empty or numeric. Unrelated keys (other ids / other cache families)
    never match.
    """
    parts = key.split(":")
    if family not in parts:
        return False
    idx = len(parts) - 1 - parts[::-1].index(family)
    rest = parts[idx + 1:]
    if not any(part in ids for part in rest):
        return False
    return all(part == "" or part.isdigit() for part in rest)


def redis_evict_qa_permission_caches(user_ids=(), role_ids=(), menu_ids=(), dept_ids=()):
    """Delete only QA-owned permission cache keys; verify a sentinel survives."""
    require_qa_targets()
    guard_key = os.environ.get("QA_REDIS_GUARD_KEY") or "foray:qa7:cache-guard"
    guard_value = "guard-%d" % os.getpid()
    redis_run("SET", guard_key, guard_value, "EX", "3600")
    specs = [("menu_role_ids", menu_ids), ("user_role_ids", user_ids),
             ("role", role_ids), ("dept_children_ids", dept_ids)]
    targets = set()
    families = {}
    observed = {}
    for family, raw_ids in specs:
        ids = {str(i) for i in raw_ids}
        if not ids:
            continue
        scanned = redis_scan("*%s*" % family)
        observed[family] = sorted(scanned)[:20]
        matched = [k for k in scanned if _cache_key_matches(k, family, ids)]
        families[family] = sorted(matched)
        targets.update(matched)
    ordered = sorted(targets)
    for start in range(0, len(ordered), 100):
        redis_run("DEL", *ordered[start:start + 100])
    alive = redis_run("GET", guard_key)
    if alive != guard_value:
        raise RuntimeError("Redis guard key %s missing after eviction: global cache clear is forbidden" % guard_key)
    return {
        "guardKey": guard_key,
        "guardIntact": True,
        "deleted": len(ordered),
        "keys": ordered,
        "families": families,
        "observed": observed,
    }


def dstr(d):
    return d.strftime("%Y-%m-%d") if hasattr(d, "strftime") else str(d)


def week_monday(d=None):
    d = d or TODAY
    return d - timedelta(days=d.weekday())


def call(method, path, token=None, params=None, body=None, idem=None, raw=False,
         files=None, headers=None, timeout=60):
    """Return {'http','code','msg','data','json','raw'}.

    `files` is {field: (filename, bytes, content_type)} and switches to multipart.
    `idem` sets Idempotency-Key (all money writes must pass it).
    """
    require_qa_targets()
    url = BASE + path
    if params:
        clean = {k: v for k, v in params.items() if v is not None}
        url += "?" + urllib.parse.urlencode(clean, doseq=True)
    hdrs = {"tenant-id": "1"}
    if token:
        hdrs["Authorization"] = "Bearer " + token
    if idem:
        hdrs["Idempotency-Key"] = idem
    if headers:
        hdrs.update(headers)
    data = None
    if files is not None:
        boundary = "----ForayQA7%s" % int(time.time() * 1000)
        chunks = []
        for name, value in (body or {}).items():
            chunks.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n" % (boundary, name, value)).encode())
        for field, (filename, content, ctype) in files.items():
            head = ("--%s\r\nContent-Disposition: form-data; name=\"%s\"; filename=\"%s\"\r\nContent-Type: %s\r\n\r\n"
                    % (boundary, field, filename, ctype))
            chunks.append(head.encode() + content + b"\r\n")
        chunks.append(("--%s--\r\n" % boundary).encode())
        data = b"".join(chunks)
        hdrs["Content-Type"] = "multipart/form-data; boundary=" + boundary
    elif body is not None:
        data = json.dumps(body, ensure_ascii=False).encode()
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, method=method, headers=hdrs)
    try:
        with qa_urlopen(req, timeout=timeout) as r:
            content = r.read()
            status = r.status
            ctype = r.headers.get("Content-Type", "")
    except QARedirectRejected:
        return {"http": 0, "code": -1, "msg": "QA HTTP target/redirect rejected", "data": None, "raw": b"", "json": None, "ctype": ""}
    except urllib.error.HTTPError as e:
        content = e.read()
        status = e.code
        ctype = e.headers.get("Content-Type", "") if e.headers else ""
    except Exception as e:  # connection refused etc.
        return {"http": 0, "code": -1, "msg": "EXC:" + str(e), "data": None, "raw": b"", "json": None, "ctype": ""}
    parsed = None
    try:
        parsed = json.loads(content.decode("utf-8"))
    except Exception:
        parsed = None
    out = {"http": status, "ctype": ctype, "raw": content[:200000]}
    if isinstance(parsed, dict):
        out.update(parsed)
    else:
        out.update({"code": -2 if raw is False else 0, "msg": "", "data": parsed, "json": parsed})
    return out


class Tokens:
    def __init__(self):
        self._t = {}

    def login(self, user, password=None):
        username = user if isinstance(user, str) else "qa%d" % user
        body = {"username": username, "password": password or DEFAULT_PASSWORD}
        r = call("POST", "/system/auth/login", body=body)
        if r.get("code") != 0:
            raise RuntimeError("login failed for %s: http=%s code=%s msg=%s" %
                               (username, r.get("http"), r.get("code"), r.get("msg")))
        self._t[username] = r["data"]["accessToken"]
        return self._t[username]

    def get(self, user):
        key = user if isinstance(user, str) else "qa%d" % user
        if key == "admin":
            key = "admin"
        if key not in self._t:
            self.login(key)
        return self._t[key]


TOKENS = Tokens()


class Results:
    def __init__(self, name):
        self.name = name
        self.items = []
        self.started = time.time()

    def check(self, name, cond, detail="", group="general"):
        ok = bool(cond)
        self.items.append({"name": name, "ok": ok, "detail": str(detail)[:2000], "group": group})
        print("[%s] %s%s" % ("PASS" if ok else "FAIL", name, (" | " + str(detail)[:400]) if detail else ""), flush=True)
        return ok

    def ok(self, r):
        return isinstance(r, dict) and r.get("code") == 0

    def expect_ok(self, name, r, group="general"):
        return self.check(name, self.ok(r), "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group)

    def expect_forbidden(self, name, r, group="general"):
        """A1 object-level 403 may be HTTP 403 or business code 403."""
        return self.check(name, r.get("http") == 403 or r.get("code") == 403,
                          "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group)

    def expect_http(self, name, r, status, group="general"):
        return self.check(name, r.get("http") == status, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group)

    def expect_code(self, name, r, code, group="general"):
        return self.check(name, r.get("code") == code, "http=%s code=%s msg=%s" % (r.get("http"), r.get("code"), r.get("msg")), group)

    def summary(self):
        passed = sum(1 for x in self.items if x["ok"])
        failed = len(self.items) - passed
        out = {
            "suite": self.name,
            "startedAt": datetime.utcnow().isoformat() + "Z",
            "durationSeconds": round(time.time() - self.started, 1),
            "passed": passed,
            "failed": failed,
            "total": len(self.items),
            "results": self.items,
        }
        out_dir = EVIDENCE
        if self.name in ("finance", "attendance", "auth"):
            out_dir = os.path.join(EVIDENCE, self.name)
            os.makedirs(out_dir, exist_ok=True)
        path = os.path.join(out_dir, "results_%s.json" % self.name)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=1)
        print("SUMMARY %s: %d passed, %d failed -> %s" % (self.name, passed, failed, path), flush=True)
        return failed


def idem(tag):
    """Deterministic per-run idempotency key (1-64 chars)."""
    run = os.environ.get("QA_RUN_ID") or str(int(time.time()))
    key = "qa7-%s-%s" % (tag, run)
    return key[:64]


def amount(x):
    """Canonical two-decimal money string for assertions."""
    return "%.2f" % float(x)


def as_num(x):
    try:
        return float(x)
    except Exception:
        return None


def near(a, b, eps=0.005):
    return a is not None and b is not None and abs(float(a) - float(b)) <= eps


def task_id_for(token, process_instance_id):
    """Find a todo task id for a process instance (BPM todo-page)."""
    r = call("GET", "/bpm/task/todo-page", token=token, params={"pageNo": 1, "pageSize": 100})
    if r.get("code") != 0:
        return None
    rows = (r.get("data") or {}).get("list") or []
    for t in rows:
        if str(t.get("processInstanceId")) == str(process_instance_id):
            return t.get("id")
    return None


def create_and_approve_application(applicant, approver, key, amount_value, items=None, category="标准件"):
    """Create a procurement application, submit it, approve via BPM, return application id.

    Retries todo-page briefly because approval tasks appear asynchronously.
    """
    at = TOKENS.get(applicant)
    ap = TOKENS.get(approver)
    body = {
        "season": "2027赛季",
        "category1": category,
        "remark": "QA7-%s 合成验收数据（隔离 env）" % key,
        "items": items or [{"materialName": "QA7-%s-物料" % key, "spec": "标准", "unit": "件",
                            "quantity": 1, "unitPrice": amount_value, "remark": "QA7 合成"}],
    }
    r = call("POST", "/foray/procurement/application/create", token=at, body=body)
    if r.get("code") != 0:
        raise RuntimeError("create application failed: %s" % (r.get("msg"),))
    data = r.get("data")
    app_id = data.get("id") if isinstance(data, dict) else data
    if isinstance(app_id, dict):
        app_id = app_id.get("id")
    r = call("POST", "/foray/procurement/application/submit", token=at,
             body={"id": app_id, "reason": "QA7 合成验收提交"})
    if r.get("code") != 0:
        raise RuntimeError("submit application %s failed: %s" % (app_id, r.get("msg")))
    sdata = r.get("data")
    if isinstance(sdata, dict):
        pid = sdata.get("processInstanceId") or sdata.get("id")
    else:
        pid = sdata
    tid = None
    for _ in range(20):
        tid = task_id_for(ap, pid) if pid else None
        if tid:
            break
        time.sleep(1)
    if not tid:
        raise RuntimeError("no BPM todo task for application %s pid=%s" % (app_id, pid))
    r = call("PUT", "/bpm/task/approve", token=ap, body={"id": tid, "reason": "QA7 合成验收通过", "variables": {}})
    if r.get("code") != 0:
        raise RuntimeError("approve application %s failed: %s" % (app_id, r.get("msg")))
    for _ in range(10):
        g = call("GET", "/foray/procurement/application/get", token=at, params={"id": app_id})
        if g.get("code") == 0 and (g.get("data") or {}).get("businessStatus") == 3:
            return app_id
        time.sleep(1)
    return app_id


def is_success(r):
    return r.get("http") in (200, 201) and r.get("code") == 0
