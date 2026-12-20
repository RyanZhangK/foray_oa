#!/usr/bin/env python3
"""OA-18 real scheduler retry / backoff / DEAD / stale reclaim / rollback QA evidence.

Runs against the isolated Actions Compose stack only.  It never mocks the delivery
path: a QA-only MySQL trigger injects real SQLSTATE 45000 failures into
system_notify_message, and a second server container runs the real in-process
scheduler with a short notify-retry cron while the main server is paused.

Covered:
  1. publish -> real INSERT failure -> FAILED/attempts/last_error/next_retry_at;
     after the real backoff deadline and with only the short-cron scheduler alive,
     the event is retried and exactly one inbox message is produced;
  2. the same event keeps failing through five real INSERT attempts (1 immediate +
     4 scheduled), recording 1/5/15/60 minute backoffs and then DEAD; after removing
     the fault, further scheduler ticks do not retry or create a message;
  3. stale PROCESSING rows (>5 min) are reclaimed by the scheduler as one failed
     attempt with the normal 1-minute backoff; after the retry becomes due, the row
     ends SENT attempts=2: one with an already-existing message takes the duplicate-key
     path and still has one message, one with its message deleted is redelivered once;
  4. a real business transaction (notice publish) rolls back when the event insert
     fails for the last recipient: no event and no message remain.

All API/DB setup uses the real backend.  Fixture rows and QA triggers are removed in
finally; the main server is unpaused and checked healthy before the script exits.
"""
import json
import os
import re
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lib import BASE, DB_HOST, DB_NAME, EVIDENCE, RESULTS, call, check, dbvals, err_brief, ok, one, save_results, sql, tok

ROOT = "/system/notify-message/"
NOTICE = "/system/notice/"
EVENT_PREFIX = "notice-publish:"
PROJECT = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT") or "foray-qa"
ENV_FILE = os.path.abspath(os.environ.get("ENV_FILE", ""))
ANSI = re.compile(r"\x1b\[[0-9;]*m")
FAULT_TABLE = "qa_notify_fault"
ATTEMPT_TABLE = "qa_notify_attempt"

if not (os.getenv("GITHUB_ACTIONS") == "true"
        and BASE == "http://127.0.0.1:48080/admin-api"
        and DB_HOST == "127.0.0.1" and DB_NAME == "foray_oa"
        and PROJECT in {f"foray-qa-{os.environ.get('GITHUB_RUN_ID')}-{os.environ.get('GITHUB_RUN_ATTEMPT')}",
                        f"foray-verify-{os.environ.get('GITHUB_RUN_ID')}-{os.environ.get('GITHUB_RUN_ATTEMPT')}"}):
    raise SystemExit("isolated Actions project required")


def run(argv, timeout=120):
    p = subprocess.run(argv, capture_output=True, text=True, timeout=timeout)
    return p.returncode, p.stdout + p.stderr


def docker_logs(name, timeout=60, tail=None):
    argv = ["docker", "logs"]
    if tail:
        argv += ["--tail", str(tail)]
    argv.append(name)
    rc, out = run(argv, timeout=timeout)
    return ANSI.sub("", out)


def server_error_excerpt(cid, since_epoch, limit=80):
    """Return only redaction-safe exception lines around a failed QA request.

    The full server log is deliberately not uploaded; this bounded excerpt is
    written into notify_retry_evidence.log only when a scenario fails, so the
    next run can distinguish trigger/DB errors from product errors.
    """
    rc, out = run(["docker", "logs", "--since", str(int(since_epoch)), cid], timeout=60)
    out = ANSI.sub("", out)
    keys = ("QA_INJECT", "qa_notify", "SQLSyntaxErrorException", "DataIntegrityViolationException",
            "DuplicateKeyException", "BadSqlGrammarException", "Cannot add or update a child row",
            "Can't update table", "Error updating database", "SQLException", "NoticeController",
            "publishIfNeeded", "publishNotifyEvent", "系统异常")
    keep = [line[:1200] for line in out.splitlines() if any(k in line for k in keys)]
    return keep[-limit:]


def write_evidence(fname, lines):
    text = "\n".join(lines)
    for key in ("FORAY_DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "FORAY_REDIS_PASSWORD"):
        val = os.environ.get(key)
        if val:
            text = text.replace(val, "[REDACTED]")
    text = re.sub(r"(?i)(Bearer\s+)[A-Za-z0-9._~+/=-]+", r"\1[REDACTED]", text)
    text = re.sub(r'(?i)("(?:password|passwd|token|secret|authorization)"\s*:\s*")[^"]*', r'\1[REDACTED]', text)
    with open(os.path.join(EVIDENCE, fname), "w", encoding="utf-8") as f:
        f.write(text + "\n")


def filter_log(text, patterns, limit=300):
    keep = []
    for line in text.splitlines():
        if any(p in line for p in patterns):
            keep.append(line[:1200])
    return keep[:limit]


def wait_until(fn, timeout=30, interval=0.5):
    end = time.time() + timeout
    last = None
    while time.time() < end:
        try:
            last = fn()
        except Exception:
            last = None
        if last:
            return last
        time.sleep(interval)
    try:
        return fn()
    except Exception:
        return None


def container_status(name):
    rc, out = run(["docker", "inspect", "-f", "{{.State.Status}}", name])
    return out.strip() if rc == 0 else "missing"


def wait_healthy(cid, timeout=120):
    end = time.time() + timeout
    status = "?"
    while time.time() < end:
        rc, out = run(["docker", "inspect", "-f",
                       "{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}", cid])
        status = out.strip()
        if status in ("healthy", "none"):
            return True
        time.sleep(3)
    print("main server health after unpause:", status)
    return False


def create_notice(title, status=1):
    r = call("POST", NOTICE + "create", tok(1), body=dict(
        title=title, content=title, type=2, status=status,
        important=False, pinned=False, fileIds=[]))
    if not (ok(r) and r.get("data")):
        raise RuntimeError("notice create failed: code=%r msg=%r" % (r.get("code"), r.get("msg")))
    return int(r["data"])


def update_notice(nid, title, status):
    return call("PUT", NOTICE + "update", tok(1), body=dict(
        id=int(nid), title=title, content=title, type=2, status=status,
        important=False, pinned=False, fileIds=[]))


def event_key(nid):
    return EVENT_PREFIX + str(int(nid))


def event_count(key):
    return int(one("SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s'" % key) or 0)


def message_count(key, uid=None):
    where = "tenant_id=1 AND event_key='%s'" % key
    if uid is not None:
        where += " AND user_id=%d" % int(uid)
    return int(one("SELECT COUNT(*) FROM system_notify_message WHERE " + where) or 0)


def event_of(key, uid=9001):
    rows = dbvals(
        "SELECT id,status,attempts,COALESCE(last_error,''),COALESCE(CAST(next_retry_at AS CHAR),''),"
        "COALESCE(CAST(update_time AS CHAR),''),COALESCE(CAST(sent_time AS CHAR),'') "
        "FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s' AND user_id=%d" % (key, int(uid)))
    return rows[0] if rows else None


def backoff_seconds(key, uid=9001):
    val = one("SELECT COALESCE(TIMESTAMPDIFF(SECOND, update_time, next_retry_at), -1) "
              "FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s' AND user_id=%d" % (key, int(uid)))
    return int(val) if val not in (None, "") else -1


def fault_hits(kind, key, uid):
    val = one("SELECT COUNT(*) FROM %s WHERE kind='%s' AND event_key='%s' AND user_id=%d"
              % (ATTEMPT_TABLE, kind, key, int(uid)))
    return int(val) if val not in (None, "") else 0


def set_fault(kind, key, uid):
    sql("INSERT IGNORE INTO %s(kind,event_key,user_id) VALUES ('%s','%s',%d)"
        % (FAULT_TABLE, kind, key, int(uid)))


def clear_fault(kind, key, uid):
    sql("DELETE FROM %s WHERE kind='%s' AND event_key='%s' AND user_id=%d"
        % (FAULT_TABLE, kind, key, int(uid)))


def cleanup_notice(nid):
    key = event_key(nid)
    sql("DELETE FROM system_notify_message WHERE tenant_id=1 AND event_key='%s'" % key)
    sql("DELETE FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s'" % key)
    sql("DELETE FROM oa_notice_receipt WHERE tenant_id=1 AND notice_id=%d" % int(nid))
    sql("DELETE FROM oa_notice_file WHERE tenant_id=1 AND notice_id=%d" % int(nid))
    sql("DELETE FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=%d" % int(nid))
    sql("DELETE FROM system_notice WHERE tenant_id=1 AND id=%d" % int(nid))


def drop_qa_db_objects():
    for stmt in ("DROP TRIGGER IF EXISTS qa_notify_msg_bi",
                 "DROP TRIGGER IF EXISTS qa_notify_event_bi",
                 "DROP TABLE IF EXISTS %s" % ATTEMPT_TABLE,
                 "DROP TABLE IF EXISTS %s" % FAULT_TABLE):
        sql(stmt)


def install_qa_db_objects():
    drop_qa_db_objects()
    # Two MyISAM tables are deliberately non-transactional:
    # - qa_notify_fault holds the injected failure markers;
    # - qa_notify_attempt is an append-only real attempt log.  A plain INSERT per
    #   trigger invocation avoids ON DUPLICATE KEY updates inside a trigger, and
    #   both the attempt rows and the marker rows survive the transaction rollback.
    sql("CREATE TABLE %s (kind varchar(24) NOT NULL, event_key varchar(128) NOT NULL, "
        "user_id bigint NOT NULL, PRIMARY KEY (kind,event_key,user_id)) "
        "ENGINE=MyISAM DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci" % FAULT_TABLE)
    sql("CREATE TABLE %s (id bigint NOT NULL AUTO_INCREMENT, kind varchar(24) NOT NULL, "
        "event_key varchar(128) NOT NULL, user_id bigint NOT NULL, PRIMARY KEY (id), "
        "KEY idx_attempt (kind,event_key,user_id)) "
        "ENGINE=MyISAM DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci" % ATTEMPT_TABLE)
    sql("""
DELIMITER $$
CREATE TRIGGER qa_notify_msg_bi BEFORE INSERT ON system_notify_message FOR EACH ROW
BEGIN
  DECLARE fail_hits INT DEFAULT 0;
  IF NEW.event_key IS NOT NULL THEN
    INSERT INTO qa_notify_attempt(kind,event_key,user_id)
      VALUES ('msg_insert', NEW.event_key, NEW.user_id);
    SELECT COUNT(*) INTO fail_hits FROM qa_notify_fault
      WHERE kind = 'msg_fail' AND BINARY event_key = BINARY NEW.event_key AND user_id = NEW.user_id;
    IF fail_hits > 0 THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'QA_INJECT_NOTIFY_FAILURE';
    END IF;
  END IF;
END$$
DELIMITER ;
""")
    # Event insert fault + attempt log (for the real business-transaction rollback test).
    sql("""
DELIMITER $$
CREATE TRIGGER qa_notify_event_bi BEFORE INSERT ON foray_notify_event FOR EACH ROW
BEGIN
  DECLARE fail_hits INT DEFAULT 0;
  IF NEW.event_key LIKE 'notice-publish:%' THEN
    INSERT INTO qa_notify_attempt(kind,event_key,user_id)
      VALUES ('event_insert', NEW.event_key, 0);
    SELECT COUNT(*) INTO fail_hits FROM qa_notify_fault
      WHERE kind = 'event_fail' AND BINARY event_key = BINARY NEW.event_key AND user_id = NEW.user_id;
    IF fail_hits > 0 THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'QA_INJECT_EVENT_FAILURE';
    END IF;
  END IF;
END$$
DELIMITER ;
""")


def probe_event_trigger():
    """Exercise the real event trigger twice before the scenarios start.

    This is a QA-only compatibility self-check: a failure here raises the actual
    MySQL error instead of leaving only an opaque API 500.  Probe rows are
    removed immediately and are never part of a business scenario.
    """
    probe_key = EVENT_PREFIX + "qa-probe-%d" % os.getpid()
    sql("DELETE FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s'" % probe_key)
    try:
        for uid in (1, 2):
            sql("INSERT INTO foray_notify_event (tenant_id,event_key,user_id,user_type,category,"
                "business_type,business_id,content,status,attempts,next_retry_at,creator,create_time,"
                "updater,update_time,deleted) VALUES (1,'%s',%d,2,'NOTICE','NOTICE','1','probe',"
                "'PENDING',0,NULL,'qa',NOW(),'qa',NOW(),0)" % (probe_key, uid))
    finally:
        sql("DELETE FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s'" % probe_key)
    return probe_key


def wait_event(key, uid, pred, timeout=30):
    return wait_until(lambda: (lambda row: row if row and pred(row) else None)(event_of(key, uid)), timeout)


def main():
    if not os.path.isfile(ENV_FILE):
        check("notify-retry: ENV_FILE exists", False, ENV_FILE)
        return save_results("results_notify_retry.json") or 1
    tok(1)
    check("notify-retry: isolated Actions project/API/DB", True,
          "project=%s base=%s db=%s" % (PROJECT, BASE, DB_NAME))

    schema_ok = (one("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
                     "AND TABLE_NAME='system_notify_message' AND COLUMN_NAME='event_key'") == "1"
                 and one("SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() "
                         "AND TABLE_NAME='foray_notify_event'") == "1")
    check("notify-retry: OA-18 schema (event_key + foray_notify_event) is present", schema_ok)
    if not schema_ok:
        raise RuntimeError("OA-18 schema missing; migration stage did not reach the QA database")

    active_ids = [int(row[0]) for row in dbvals(
        "SELECT id FROM system_users WHERE tenant_id=1 AND status=0 AND deleted=0 ORDER BY id")]
    active = len(active_ids)
    check("notify-retry: active recipients include 9001 and at least 3 users",
          active >= 3 and 9001 in active_ids and 1 in active_ids, (active, active_ids[:6]))
    if active < 3:
        raise RuntimeError("not enough active recipients for rollback scenario")

    rc, out = run(["docker", "compose", "-p", PROJECT, "--env-file", ENV_FILE, "ps", "-q", "server"])
    cid = out.strip().splitlines()[0] if out.strip() else ""
    if not cid:
        check("notify-retry: main server container exists", False, out[-500:])
        return save_results("results_notify_retry.json") or 1
    rc, out = run(["docker", "inspect", "-f", "{{.Config.Image}}", cid])
    image = out.strip()
    rc, out = run(["docker", "inspect", "-f", "{{json .NetworkSettings.Networks}}", cid])
    networks = json.loads(out.strip())
    network = sorted(networks.keys())[0]
    check("notify-retry: resolved main server image/network", bool(image and network),
          "image=%s network=%s" % (image, network))

    baselines = {k: int(one("SELECT COUNT(*) FROM %s" % table) or 0) for k, table in (
        ("events", "foray_notify_event"),
        ("messages", "system_notify_message"),
        ("notices", "system_notice"),
    )}

    marker = "QA-OA18-SCHED-%d-%d" % (os.getpid(), int(time.time()))
    notices = {}
    runtime = {"project": PROJECT, "env_file": ENV_FILE, "notices": notices, "baselines": baselines}
    short_name = "qa-notify-%d" % os.getpid()
    short_started = False
    paused = False
    cleanup_ok = True

    def cleanup():
        nonlocal cleanup_ok
        # Capture the short scheduler log before removing the container.
        try:
            if short_started:
                runtime["short_log"] = docker_logs(short_name)
        except Exception as e:
            print("short log capture warning:", err_brief(e, 160))
        run(["docker", "rm", "-f", short_name])
        # Drop triggers before the MyISAM counter table.
        try:
            drop_qa_db_objects()
        except Exception as e:
            cleanup_ok = False
            check("notify-retry: QA triggers/counter cleaned", False, err_brief(e))
        for nid in notices.values():
            if nid is None:
                continue
            try:
                cleanup_notice(nid)
            except Exception as e:
                cleanup_ok = False
                check("notify-retry: notice %s cleaned" % nid, False, err_brief(e))
        # Compare counts while the main server is still paused, so its scheduler cannot
        # consume unrelated events during the baseline check.
        after = {k: int(one("SELECT COUNT(*) FROM %s" % table) or 0) for k, table in (
            ("events", "foray_notify_event"),
            ("messages", "system_notify_message"),
            ("notices", "system_notice"),
        )}
        check("notify-retry: cleanup restores event/message/notice baselines",
              cleanup_ok and after == baselines, "before=%s after=%s" % (baselines, after))
        if notices:
            check("notify-retry: all QA notices/events/messages removed",
                  all(event_count(event_key(n)) == 0 and message_count(event_key(n)) == 0
                      for n in notices.values() if n is not None))
        # Restore the main server even on a failed test.
        if paused:
            rc, out = run(["docker", "unpause", cid])
            if rc != 0:
                cleanup_ok = False
                check("notify-retry: main server unpaused", False, out[-400:])
            else:
                healthy = wait_healthy(cid)
                check("notify-retry: main server unpaused and healthy", healthy)
        # Evidence file is written after the short log is captured; contains only
        # redacted log excerpts and synthetic fixture identifiers.
        try:
            lines = [
                "OA-18 real scheduler retry/backoff/DEAD/stale-reclaim/rollback evidence",
                "project=%s env_file=%s" % (PROJECT, ENV_FILE),
                "notices=%s" % runtime.get("notices"),
                "event_ids=%s" % runtime.get("event_ids"),
                "baselines=%s" % baselines,
                "final_counts=%s" % after,
                "final_events=%s" % runtime.get("final_events"),
                "assertions=" + json.dumps(RESULTS, ensure_ascii=False),
            ]
            patterns = ["runNotifyRetry", "重试投递站内信事件", "ForayInProcessJobScheduler][已启用",
                        "deliverInTransaction", "dispatchEvent", "QA_INJECT"]
            for k, v in (runtime.get("event_ids") or {}).items():
                if isinstance(v, int):
                    patterns += ["[dispatchEvent][事件(%d)" % v, "[deliverInTransaction][事件(%d)" % v]
            if runtime.get("server_diag"):
                lines += ["=== main server failed-request diagnostic lines ==="] + runtime["server_diag"]
            if runtime.get("main_initial_log"):
                lines += ["=== main server initial failure lines ==="] + filter_log(runtime["main_initial_log"], patterns)
            if runtime.get("short_log"):
                lines += ["=== short scheduler log lines ==="] + filter_log(runtime["short_log"], patterns)
            write_evidence("notify_retry_evidence.log", lines)
        except Exception as e:
            print("evidence file warning:", err_brief(e, 160))

    try:
        install_qa_db_objects()
        check("notify-retry: QA MyISAM counter + real DB triggers installed", True,
              "triggers=qa_notify_msg_bi/qa_notify_event_bi")
        prod_coll = one(
            "SELECT COLLATION_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
            "AND TABLE_NAME='foray_notify_event' AND COLUMN_NAME='event_key'")
        qa_colls = [row[0] for row in dbvals(
            "SELECT COLLATION_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
            "AND TABLE_NAME IN ('%s','%s') AND COLUMN_NAME='event_key' ORDER BY TABLE_NAME"
            % (FAULT_TABLE, ATTEMPT_TABLE))]
        check("notify-retry: QA event_key columns use the product event collation",
              len(qa_colls) == 2 and all(c == prod_coll for c in qa_colls),
              "product=%s qa=%s" % (prod_coll, qa_colls))
        probe_key = probe_event_trigger()
        check("notify-retry: QA trigger preflight logs two real event inserts",
              fault_hits("event_insert", probe_key, 0) == 2,
              "probe_attempts=%s" % fault_hits("event_insert", probe_key, 0))

        # Drafts: no events on draft creation, so the event keys are known before publish.
        n1 = create_notice(marker + "-retry", status=1)
        n2 = create_notice(marker + "-dead", status=1)
        n4 = create_notice(marker + "-rollback", status=1)
        notices.update(retry=n1, dead=n2, rollback=n4)
        check("notify-retry: three draft notices created without events",
              all(event_count(event_key(n)) == 0 for n in (n1, n2, n4)), (n1, n2, n4))

        # ---- 4) real business transaction rollback ----
        k4 = event_key(n4)
        target_uid = max(active_ids)  # Notice publisher iterates system_users ORDER BY id.
        policy_before = dbvals(
            "SELECT COALESCE(important,0),COALESCE(pinned,0),COALESCE(CAST(publish_at AS CHAR),'') "
            "FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=%d" % n4)
        set_fault("event_fail", k4, target_uid)
        diag_since = time.time() - 1
        r4 = update_notice(n4, marker + "-rollback", 0)
        if not ok(r4):
            runtime.setdefault("server_diag", []).extend(server_error_excerpt(cid, diag_since))
        check("notify-retry: publish fails when the last recipient's event INSERT fails",
              not ok(r4), "code=%s msg=%s" % (r4.get("code"), r4.get("msg")))
        check("notify-retry: rollback left notice draft unchanged",
              one("SELECT CAST(status AS CHAR) FROM system_notice WHERE tenant_id=1 AND id=%d" % n4) == "1",
              one("SELECT CAST(status AS CHAR) FROM system_notice WHERE tenant_id=1 AND id=%d" % n4))
        attempted = fault_hits("event_insert", k4, 0)
        check("notify-retry: rollback attempted event inserts for all active recipients (real transaction)",
              attempted == active, "insert_attempts=%d active=%d" % (attempted, active))
        policy_after = dbvals(
            "SELECT COALESCE(important,0),COALESCE(pinned,0),COALESCE(CAST(publish_at AS CHAR),'') "
            "FROM oa_notice_policy WHERE tenant_id=1 AND notice_id=%d" % n4)
        check("notify-retry: rollback left zero events/messages and the draft policy row unchanged",
              event_count(k4) == 0 and message_count(k4) == 0 and policy_after == policy_before,
              "events=%d messages=%d policy_before=%s policy_after=%s" %
              (event_count(k4), message_count(k4), policy_before, policy_after))
        clear_fault("event_fail", k4, target_uid)

        # ---- 3) baseline normal publication for stale-PROCESSING scenarios ----
        n3_since = time.time() - 1
        try:
            n3 = create_notice(marker + "-stale", status=0)
        except Exception:
            runtime.setdefault("server_diag", []).extend(server_error_excerpt(cid, n3_since))
            raise
        notices["stale"] = n3
        k3 = event_key(n3)
        sent3 = wait_until(lambda: event_count(k3) == active
                           and int(one("SELECT COUNT(*) FROM foray_notify_event WHERE tenant_id=1 AND event_key='%s' "
                                       "AND status='SENT'" % k3) or 0) == active
                           and message_count(k3) == active, timeout=40)
        check("notify-retry: normal notice published with all events SENT and one message each",
              sent3 is True, (event_count(k3), active, message_count(k3)))

        # ---- 1) first failure + real backoff + scheduled retry ----
        k1 = event_key(n1)
        set_fault("msg_fail", k1, 9001)
        r1 = update_notice(n1, marker + "-retry", 0)
        check("notify-retry: publish with one injected message failure is accepted",
              ok(r1), (r1.get("code"), r1.get("msg")))
        e1 = wait_event(k1, 9001, lambda e: e[1] == "FAILED" and e[2] == "1", timeout=30)
        check("notify-retry: first real DB INSERT failure -> FAILED attempts=1",
              bool(e1) and e1[1] == "FAILED" and e1[2] == "1"
              and "SQL state [45000]" in e1[3] and "error code [1644]" in e1[3]
              and fault_hits("msg_insert", k1, 9001) == 1, e1)
        delta1 = backoff_seconds(k1, 9001)
        check("notify-retry: initial failure schedules ~1 minute backoff",
              50 <= delta1 <= 75, "delta=%ss row=%s" % (delta1, event_of(k1, 9001)))
        check("notify-retry: failed first attempt wrote no message; trigger saw one real insert",
              message_count(k1, 9001) == 0 and fault_hits("msg_insert", k1, 9001) == 1,
              (message_count(k1, 9001), fault_hits("msg_insert", k1, 9001)))
        # Remove the fault after the initial failure so the real scheduled retry can succeed.
        clear_fault("msg_fail", k1, 9001)

        # ---- 2) second draft: keep failing into DEAD ----
        k2 = event_key(n2)
        set_fault("msg_fail", k2, 9001)
        r2 = update_notice(n2, marker + "-dead", 0)
        check("notify-retry: dead-letter notice publish is accepted", ok(r2), (r2.get("code"), r2.get("msg")))
        e2 = wait_event(k2, 9001, lambda e: e[1] == "FAILED" and e[2] == "1", timeout=30)
        check("notify-retry: dead-letter notice initial real failure -> FAILED attempts=1",
              bool(e2) and e2[1] == "FAILED" and e2[2] == "1"
              and "SQL state [45000]" in e2[3] and "error code [1644]" in e2[3]
              and fault_hits("msg_insert", k2, 9001) == 1, e2)
        check("notify-retry: dead-letter initial backoff ~1 minute and no message",
              50 <= backoff_seconds(k2, 9001) <= 75 and message_count(k2, 9001) == 0,
              "delta=%ss msgs=%d" % (backoff_seconds(k2, 9001), message_count(k2, 9001)))

        # Capture the main server's initial failure log before pausing it.
        runtime["main_initial_log"] = docker_logs(cid, tail=5000)
        e1_row, e2_row = event_of(k1, 9001), event_of(k2, 9001)
        runtime["event_ids"] = {"n1": None, "n2": None, "n3_9001": None, "n3_9002": None}
        if e1_row:
            runtime["event_ids"]["n1"] = int(e1_row[0])
        if e2_row:
            runtime["event_ids"]["n2"] = int(e2_row[0])
        original_next_1 = e1_row[4] if e1_row else ""
        check("notify-retry: main server's afterCommit failure left retry deadline in the future",
              bool(original_next_1) and original_next_1 > (e1_row[5] if e1_row else ""),
              "next_retry_at=%s update_time=%s" % (original_next_1, e1_row[5] if e1_row else ""))

        # Pause the main server: from here on only the short-cron scheduler can deliver.
        rc, out = run(["docker", "pause", cid])
        paused = rc == 0
        check("notify-retry: main server paused before scheduled retries", paused, out[-300:])
        if not paused:
            raise RuntimeError("docker pause failed")
        # N2's initial ~1 minute backoff was already verified.  Freeze it before the
        # short-cron server starts so its later attempts can be driven one at a time
        # without the scheduler opportunistically consuming attempt #2 during startup.
        sql("UPDATE foray_notify_event SET next_retry_at=NOW() + INTERVAL 1 DAY "
            "WHERE id=%d AND tenant_id=1 AND status='FAILED' AND attempts=1" % int(e2_row[0]))
        frozen2 = event_of(k2, 9001)
        check("notify-retry: second event still FAILED attempts=1 with verified initial backoff; later rounds fast-forwarded",
              bool(frozen2) and frozen2[1] == "FAILED" and frozen2[2] == "1" and frozen2[4] != "", frozen2)
        # The retry must be no earlier than the recorded backoff deadline.  Wait until
        # the DB clock is past that deadline with no scheduler running, then inspect.
        remaining = int(one("SELECT COALESCE(TIMESTAMPDIFF(SECOND, NOW(), next_retry_at), 9999) "
                            "FROM foray_notify_event WHERE id=%d" % int(e1_row[0])) or 9999)
        wait_deadline = time.time() + max(0, remaining) + 20
        while time.time() < wait_deadline:
            left = int(one("SELECT COALESCE(TIMESTAMPDIFF(SECOND, NOW(), next_retry_at), 9999) "
                           "FROM foray_notify_event WHERE id=%d" % int(e1_row[0])) or 9999)
            if left <= -1:
                break
            time.sleep(1)
        before_due = event_of(k1, 9001)
        check("notify-retry: past the real backoff deadline no scheduler ran; event still FAILED attempts=1",
              bool(before_due) and before_due[1] == "FAILED" and before_due[2] == "1"
              and message_count(k1, 9001) == 0, before_due)

        short = "qa-notify-%d" % os.getpid()
        run(["docker", "rm", "-f", short])
        rc, out = run(["docker", "run", "-d", "--name", short, "--network", network,
                       "--env-file", ENV_FILE,
                       "-e", "TZ=Asia/Shanghai",
                       "-e", "FORAY_DB_HOST=mysql", "-e", "FORAY_DB_PORT=3306",
                       "-e", "FORAY_REDIS_HOST=redis", "-e", "FORAY_REDIS_PORT=6379",
                       "-e", "FORAY_REDIS_DATABASE=0", "-e", "FORAY_SECURITY_MOCK_ENABLE=false",
                       "-e", "FORAY_XXL_JOB_ENABLED=false", "-e", "FORAY_IN_PROCESS_JOB_ENABLED=true",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_NOTIFY_RETRY_CRON=*/2 * * * * ?",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_REMINDER_CRON=0 0 0 1 1 ?",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_NORMAL_SETTLE_CRON=0 0 0 1 1 ?",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_COMPENSATION_CRON=0 0 0 1 1 ?",
                       image], timeout=60)
        short_started = rc == 0
        check("notify-retry: isolated short-cron server started", short_started, out[-400:] if rc != 0 else short)
        if not short_started:
            raise RuntimeError("short scheduler container failed to start")
        logs = ""
        startup = False
        deadline = time.time() + 240
        while time.time() < deadline:
            logs = docker_logs(short)
            if "ForayInProcessJobScheduler][已启用" in logs and "站内信重试 cron=*/2" in logs:
                startup = True
                break
            if container_status(short) in ("exited", "dead"):
                break
            time.sleep(3)
        check("notify-retry: short-cron server startup proves real in-process scheduler cron",
              startup, "|".join(filter_log(logs, ["ForayInProcessJobScheduler", "已启用"]))[:900])
        if not startup:
            raise RuntimeError("short-cron scheduler did not start")

        # 1) scheduler retry after backoff -> SENT attempts=2, one message, first insert + retry = 2 hits.
        e1_sent = wait_event(k1, 9001, lambda e: e[1] == "SENT" and e[2] == "2", timeout=45)
        delta_sent = one("SELECT COALESCE(TIMESTAMPDIFF(SECOND, '%s', sent_time), -9999) "
                         "FROM foray_notify_event WHERE id=%d" % (original_next_1, int(e1_row[0])))
        check("notify-retry: scheduled retry after backoff -> SENT attempts=2 after next_retry_at",
              bool(e1_sent) and e1_sent[6] != "" and int(delta_sent or -9999) >= 0,
              "row=%s sent_minus_due=%ss" % (e1_sent, delta_sent))
        check("notify-retry: retry produced exactly one message and trigger saw exactly 2 real INSERTs",
              message_count(k1, 9001) == 1 and fault_hits("msg_insert", k1, 9001) == 2,
              (message_count(k1, 9001), fault_hits("msg_insert", k1, 9001)))
        logs = docker_logs(short)
        check("notify-retry: scheduler log proves retry handler ran",
              "runNotifyRetry" in logs and "重试投递站内信事件" in logs,
              "|".join(filter_log(logs, ["runNotifyRetry", "重试投递站内信事件"]))[:900])

        # 2) drive real attempts 2..5; shorten only the waiting period by setting next_retry_at due.
        expected_backoff = {2: 300, 3: 900, 4: 3600}
        dead_ok = False
        for attempt in (2, 3, 4):
            sql("UPDATE foray_notify_event SET next_retry_at=NOW() - INTERVAL 1 SECOND "
                "WHERE id=%d AND tenant_id=1 AND status='FAILED' AND attempts=%d" % (int(e2_row[0]), attempt - 1))
            row = wait_event(k2, 9001, lambda e, a=attempt: e[1] == "FAILED" and e[2] == str(a), timeout=25)
            delta = backoff_seconds(k2, 9001)
            check("notify-retry: real scheduled failure #%d -> attempts=%d, backoff ~%ds" %
                  (attempt, attempt, expected_backoff[attempt]),
                  bool(row) and abs(delta - expected_backoff[attempt]) <= 10
                  and "SQL state [45000]" in row[3] and "error code [1644]" in row[3]
                  and fault_hits("msg_insert", k2, 9001) == attempt,
                  "row=%s delta=%ss hits=%d" % (row, delta, fault_hits("msg_insert", k2, 9001)))
        sql("UPDATE foray_notify_event SET next_retry_at=NOW() - INTERVAL 1 SECOND "
            "WHERE id=%d AND tenant_id=1 AND status='FAILED' AND attempts=4" % int(e2_row[0]))
        dead_row = wait_event(k2, 9001, lambda e: e[1] == "DEAD" and e[2] == "5", timeout=25)
        check("notify-retry: real scheduled failure #5 -> DEAD attempts=5 with no next retry",
              bool(dead_row) and dead_row[4] == ""
              and "SQL state [45000]" in dead_row[3] and "error code [1644]" in dead_row[3]
              and fault_hits("msg_insert", k2, 9001) == 5, dead_row)
        check("notify-retry: five real INSERT attempts recorded and zero messages delivered",
              fault_hits("msg_insert", k2, 9001) == 5 and message_count(k2, 9001) == 0,
              (fault_hits("msg_insert", k2, 9001), message_count(k2, 9001)))
        logs = docker_logs(short)
        short_fail_lines = filter_log(logs, ["[dispatchEvent][事件(%d) 投递失败" % int(e2_row[0])])
        check("notify-retry: short scheduler log records four scheduled failure attempts",
              len(short_fail_lines) >= 4, "scheduled_failure_lines=%d" % len(short_fail_lines))
        # Remove the fault; DEAD must not be retried automatically even though an INSERT would now succeed.
        clear_fault("msg_fail", k2, 9001)
        time.sleep(8)
        stable = event_of(k2, 9001)
        check("notify-retry: DEAD is not auto-retried after fault removal (several cron ticks)",
              bool(stable) and stable[1] == "DEAD" and stable[2] == "5"
              and fault_hits("msg_insert", k2, 9001) == 5 and message_count(k2, 9001) == 0,
              "row=%s hits=%s msgs=%d" % (stable, fault_hits("msg_insert", k2, 9001), message_count(k2, 9001)))
        dead_ok = True

        # 3) stale PROCESSING reclaim: A) message already exists -> duplicate-key path, still one;
        #    B) message deleted -> reclaimed and redelivered exactly once.
        # An interrupted PROCESSING delivery counts as one failed attempt with the normal
        # 1-minute backoff; after the retry becomes due, delivery is attempt #2.
        a = event_of(k3, 9001)
        b = event_of(k3, 9002)
        runtime["event_ids"]["n3_9001"] = int(a[0])
        runtime["event_ids"]["n3_9002"] = int(b[0])
        hits_before_a = fault_hits("msg_insert", k3, 9001)
        sql("UPDATE foray_notify_event SET status='PROCESSING',attempts=0,sent_time=NULL,"
            "next_retry_at=NULL,last_error=NULL,update_time=NOW() - INTERVAL 6 MINUTE WHERE id=%d" % int(a[0]))
        a_reclaimed = wait_event(k3, 9001,
                                 lambda e: e[1] == "FAILED" and e[2] == "1" and e[4] != "", timeout=30)
        a_backoff = backoff_seconds(k3, 9001)
        check("notify-retry: stale PROCESSING with existing message reclaimed -> FAILED attempts=1 with ~60s backoff",
              bool(a_reclaimed) and 55 <= a_backoff <= 65 and "投递中断，已回收重试" in a_reclaimed[3],
              "row=%s backoff=%ss" % (a_reclaimed, a_backoff))
        sql("UPDATE foray_notify_event SET next_retry_at=NOW() - INTERVAL 1 SECOND "
            "WHERE id=%d AND tenant_id=1 AND status='FAILED' AND attempts=1" % int(a[0]))
        a_done = wait_event(k3, 9001, lambda e: e[1] == "SENT" and e[2] == "2", timeout=30)
        a_logs = docker_logs(short)
        dup_lines = filter_log(a_logs, ["[deliverInTransaction][事件(%d) 对应的站内信已存在" % int(a[0])])
        check("notify-retry: stale PROCESSING with existing message delivered after backoff -> SENT attempts=2",
              bool(a_done) and a_done[6] != "" and message_count(k3, 9001) == 1,
              "row=%s msgs=%d" % (a_done, message_count(k3, 9001)))
        check("notify-retry: reclaim duplicate path did not create a second message; trigger saw a real retry INSERT",
              message_count(k3, 9001) == 1 and fault_hits("msg_insert", k3, 9001) == hits_before_a + 1
              and len(dup_lines) >= 1,
              "hits_before=%d hits_after=%d dup_log=%d" %
              (hits_before_a, fault_hits("msg_insert", k3, 9001), len(dup_lines)))

        hits_before_b = fault_hits("msg_insert", k3, 9002)
        sql("DELETE FROM system_notify_message WHERE tenant_id=1 AND event_key='%s' AND user_id=9002" % k3)
        sql("UPDATE foray_notify_event SET status='PROCESSING',attempts=0,sent_time=NULL,"
            "next_retry_at=NULL,last_error=NULL,update_time=NOW() - INTERVAL 6 MINUTE WHERE id=%d" % int(b[0]))
        b_reclaimed = wait_event(k3, 9002,
                                 lambda e: e[1] == "FAILED" and e[2] == "1" and e[4] != "", timeout=30)
        b_backoff = backoff_seconds(k3, 9002)
        check("notify-retry: stale PROCESSING without message reclaimed -> FAILED attempts=1 with ~60s backoff",
              bool(b_reclaimed) and 55 <= b_backoff <= 65 and "投递中断，已回收重试" in b_reclaimed[3],
              "row=%s backoff=%ss" % (b_reclaimed, b_backoff))
        sql("UPDATE foray_notify_event SET next_retry_at=NOW() - INTERVAL 1 SECOND "
            "WHERE id=%d AND tenant_id=1 AND status='FAILED' AND attempts=1" % int(b[0]))
        b_done = wait_event(k3, 9002, lambda e: e[1] == "SENT" and e[2] == "2", timeout=30)
        check("notify-retry: stale PROCESSING without message delivered after backoff -> SENT attempts=2",
              bool(b_done) and b_done[6] != "" and message_count(k3, 9002) == 1,
              "row=%s msgs=%d" % (b_done, message_count(k3, 9002)))
        check("notify-retry: reclaimed redelivery occurred exactly once (trigger attempt +1, message=1)",
              message_count(k3, 9002) == 1 and fault_hits("msg_insert", k3, 9002) == hits_before_b + 1,
              "hits_before=%d hits_after=%d msgs=%d" %
              (hits_before_b, fault_hits("msg_insert", k3, 9002), message_count(k3, 9002)))
        logs = docker_logs(short)
        check("notify-retry: scheduler log proves the reclaim cycle delivered work",
              "重试投递站内信事件" in logs, "|".join(filter_log(logs, ["重试投递站内信事件"]))[:900])

        runtime["assertion_snapshot"] = [
            {"name": r["name"], "ok": r["ok"], "detail": r["detail"]} for r in RESULTS
        ]
        runtime["final_events"] = {
            "retry": event_of(k1, 9001), "dead": event_of(k2, 9001),
            "stale_9001": event_of(k3, 9001), "stale_9002": event_of(k3, 9002),
            "rollback_count": event_count(k4),
        }
        check("notify-retry: all four scenarios have final evidence", dead_ok and bool(runtime["final_events"]))
    finally:
        cleanup()

    return save_results("results_notify_retry.json")


if __name__ == "__main__":
    try:
        nfail = main()
    except Exception as e:
        # Keep the tail: sql() puts the real MySQL stderr after the SQL text, and
        # the SQL itself can be long.  err_brief's head-only truncation would
        # hide the actual error.
        msg = str(e).replace("\r", " ").replace("\n", " ")
        print("ERROR:", type(e).__name__, "tail:", msg[-3500:])
        try:
            save_results("results_notify_retry.json")
        except Exception:
            pass
        nfail = 1
    sys.exit(1 if nfail else 0)
