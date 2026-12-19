#!/usr/bin/env python3
"""Current-run backup/restore verification on the isolated Compose MySQL.

Dumps the app DB with mysqldump (inside the compose mysql container, no host client
version assumptions), restores into a throw-away database, compares schema fingerprint
and per-table CHECKSUM, and checks the key QA fixture counts. Does not modify the app DB.
Full release drill (failure injection / migration rollback / old-image rollback) is run
by release-verify / t23 and evidenced separately.
"""
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lib import err_brief, DB_HOST, DB_NAME, DB_PASS, DB_PORT, DB_USER, EVIDENCE, TASK_STATE_CREATED, check, dbvals, one, save_results, sql

PROJECT = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT") or "foray-qa"
_env_file = os.environ.get("ENV_FILE", "")
ENV_FILE = os.path.abspath(_env_file) if _env_file else ""
RESTORE_DB = "foray_qa_restore_%d" % os.getpid()
LOG = os.environ.get("QA_RECOVERY_LOG") or os.path.join(EVIDENCE, "recovery.log")


def log(msg):
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(msg + "\n")
    print(msg)


def ck(name, cond, detail=""):
    ok_ = check(name, cond, detail)
    log(("OK: " if ok_ else "FAIL: ") + name + (" | " + str(detail) if detail else ""))
    return ok_


def table_list(db):
    return [r[0] for r in dbvals("SELECT table_name FROM information_schema.tables WHERE table_schema='%s' AND table_type='BASE TABLE' ORDER BY table_name" % db, db=db)]


def schema_fp(db):
    rows = dbvals(
        "SELECT table_name,column_name,column_type,is_nullable,column_default,extra,ordinal_position "
        "FROM information_schema.columns WHERE table_schema='%s' ORDER BY table_name,ordinal_position" % db, db=db)
    cols = "\n".join("|".join("" if x is None else str(x) for x in r) for r in rows)
    rows = dbvals(
        "SELECT table_name,index_name,non_unique,seq_in_index,column_name "
        "FROM information_schema.statistics WHERE table_schema='%s' ORDER BY table_name,index_name,seq_in_index" % db, db=db)
    idx = "\n".join("|".join("" if x is None else str(x) for x in r) for r in rows)
    return hashlib.sha256((cols + "\n--\n" + idx).encode()).hexdigest()


def checksums(db, tables):
    out = {}
    for t in tables:
        rows = dbvals("CHECKSUM TABLE `%s`" % t, db=db)
        out[t] = rows[0][-1] if rows else "?"
    return out


def dump_database(path):
    argv = ["docker", "compose", "-p", PROJECT]
    if ENV_FILE:
        argv += ["--env-file", ENV_FILE]
    argv += ["exec", "-T", "mysql", "sh", "-c",
             # --hex-blob: ACT_GE_BYTEARRAY 等二进制列按 0x.. 输出，保证 dump 是合法 UTF-8、
             # 可被 Python 文本读取后再经 mysql 客户端原样导入；否则默认输出会含非法字节。
             'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump --default-character-set=utf8mb4 --hex-blob -uroot --single-transaction --routines --triggers --set-gtid-purged=OFF "$1"',
             "sh", DB_NAME]
    with open(path, "wb") as f:
        p = subprocess.run(argv, stdout=f, stderr=subprocess.PIPE)
    return p.returncode, p.stderr.decode("utf-8", "replace")


def main():
    open(LOG, "w", encoding="utf-8").close()
    log("RECOVERY START source=%s restore=%s" % (DB_NAME, RESTORE_DB))
    # fixture counts after API tests (before browser): this is the data under backup
    ck("fixture: 138 procurement applications", one("SELECT COUNT(*) FROM foray_procurement_application") == "138")
    ck("fixture: 1000 schedule history rows", one("SELECT COUNT(*) FROM foray_schedule WHERE id BETWEEN 20001 AND 21000") == "1000")
    ck("fixture: 3 attendance baseline summaries", one("SELECT COUNT(*) FROM foray_attendance_weekly_summary") == "3")
    ck("fixture: 16 punches / 1 leave / 0 settlement logs",
       one("SELECT CONCAT((SELECT COUNT(*) FROM foray_attendance_punch),'/',(SELECT COUNT(*) FROM foray_attendance_leave),'/',(SELECT COUNT(*) FROM foray_attendance_settlement_log))") == "16/1/0")
    pre = one("SELECT CONCAT(IF(a.business_status IN (1,2),'inflight','bad'),'/',IFNULL(a.process_instance_id,'NULL'),'/',(SELECT COUNT(*) FROM ACT_RU_TASK t WHERE t.PROC_INST_ID_=a.process_instance_id AND t.ASSIGNEE_='9002' AND t.STATE_='%s'),'/',(SELECT IFNULL(MIN(t.STATE_),'') FROM ACT_RU_TASK t WHERE t.PROC_INST_ID_=a.process_instance_id AND t.ASSIGNEE_='9002')) FROM foray_procurement_application a WHERE a.id=30001" % TASK_STATE_CREATED)
    ck("pre-browser todo preserved: fixture 30001 in flight with real qa9002 BPM task state=created (same condition as prep/R35a; not cleaned by tests/recovery)",
       pre is not None and pre.startswith("inflight/") and pre.endswith("/1/" + TASK_STATE_CREATED) and "NULL" not in pre and "SUBMITTING" not in pre, pre)

    tmpdir = tempfile.mkdtemp(prefix="qa-recovery-")
    dump = os.path.join(tmpdir, "backup.sql")
    try:
        rc, err = dump_database(dump)
        ck("backup: mysqldump exit 0 and non-empty", rc == 0 and os.path.getsize(dump) > 100000,
           "rc=%s size=%s stderr_tail=%s" % (rc, os.path.getsize(dump) if os.path.exists(dump) else 0, err[-300:]))
        if rc != 0:
            return save_results("results_recovery.json") or 1
        size = os.path.getsize(dump)
        log("backup size=%d sha256=%s" % (size, hashlib.sha256(open(dump, "rb").read()).hexdigest()))

        sql("DROP DATABASE IF EXISTS `%s`; CREATE DATABASE `%s` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" % (RESTORE_DB, RESTORE_DB))
        try:
            data = open(dump, encoding="utf-8").read()
        except UnicodeDecodeError as e:
            ck("restore: dump is UTF-8 text (mysqldump --hex-blob)", False, err_brief(e))
            log("FAIL: dump not UTF-8: %s" % err_brief(e))
            return save_results("results_recovery.json") or 1
        sql(data, db=RESTORE_DB)
        ck("restore: dump imported into isolated database", True, "bytes=%d" % len(data))

        src_tables = table_list(DB_NAME)
        dst_tables = table_list(RESTORE_DB)
        ck("restore: table list equals source", src_tables == dst_tables,
           "source=%d restore=%d missing=%s extra=%s" % (len(src_tables), len(dst_tables), sorted(set(src_tables) - set(dst_tables))[:10], sorted(set(dst_tables) - set(src_tables))[:10]))
        s1, s2 = schema_fp(DB_NAME), schema_fp(RESTORE_DB)
        ck("restore: schema (columns/indexes) fingerprint equals source", s1 == s2, "src=%s restore=%s" % (s1[:16], s2[:16]))
        c1, c2 = checksums(DB_NAME, src_tables), checksums(RESTORE_DB, dst_tables)
        diffs = [t for t in src_tables if c1.get(t) != c2.get(t)]
        ck("restore: per-table CHECKSUM equals source for all %d tables" % len(src_tables), not diffs,
           "diff_tables=%s" % diffs[:20])
        ck("restore: restored fixture counts match",
           one("SELECT COUNT(*) FROM foray_procurement_application", db=RESTORE_DB) == "138" and
           one("SELECT COUNT(*) FROM foray_schedule WHERE id BETWEEN 20001 AND 21000", db=RESTORE_DB) == "1000" and
           one("SELECT COUNT(*) FROM foray_attendance_weekly_summary", db=RESTORE_DB) == "3",
           "apps=%s hist=%s summaries=%s" % (
               one("SELECT COUNT(*) FROM foray_procurement_application", db=RESTORE_DB),
               one("SELECT COUNT(*) FROM foray_schedule WHERE id BETWEEN 20001 AND 21000", db=RESTORE_DB),
               one("SELECT COUNT(*) FROM foray_attendance_weekly_summary", db=RESTORE_DB)))
        ck("source DB untouched by restore test (fixture counts still intact)",
           one("SELECT COUNT(*) FROM foray_procurement_application") == "138" and
           one("SELECT COUNT(*) FROM foray_schedule WHERE id BETWEEN 20001 AND 21000") == "1000")
        log("RECOVERY_OK: backup/restore schema+checksum verified (%d tables, %d bytes)" % (len(src_tables), size))
    finally:
        try:
            sql("DROP DATABASE IF EXISTS `%s`" % RESTORE_DB)
        except Exception as e:
            log("cleanup drop restore DB failed: %s" % err_brief(e))
        shutil.rmtree(tmpdir, ignore_errors=True)
    return save_results("results_recovery.json")


if __name__ == "__main__":
    try:
        nfail = main()
    except Exception as e:
        log("FAIL: recovery exception: %s" % err_brief(e))
        try:
            save_results("results_recovery.json")
        except Exception:
            pass
        nfail = 1
    sys.exit(1 if nfail else 0)
