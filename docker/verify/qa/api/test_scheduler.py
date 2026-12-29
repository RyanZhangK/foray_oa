#!/usr/bin/env python3
"""OA-14 scheduler execution test on the isolated Compose stack.

Uses the same server image as the running stack and a second container joined to the
Compose network, with short cron expressions. The main server is paused while the
short-cron instance runs so only one process can claim reminders (works for local
and CI). Verifies:
  - in-process scheduler enabled with short crons; normal settle creates the W-7 version
    for 9003; second run reuses it (no duplicate version);
  - compensation creates the missing W-14 version for 9004 (batch bounded) and drains;
  - a due reminder inserted in DB is claimed/sent (status 0 -> 2) by the reminder job;
  - mutual exclusion: xxl.job.enabled=true + in-process.enabled=true fails startup.
Restores the DB fixture baseline and unpauses the main server in finally.
"""
import json
import os
import re
import subprocess
import sys
import time
from datetime import timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lib import err_brief, EVIDENCE, W, check, dstr, one, require_qa_targets, save_results, sql

PROJECT = os.environ.get("COMPOSE_PROJECT_NAME") or os.environ.get("PROJECT") or "foray-qa"
ENV_FILE = os.path.abspath(os.environ.get("ENV_FILE", ""))
ANSI = re.compile(r"\x1b\[[0-9;]*m")


def run(argv, timeout=120):
    p = subprocess.run(argv, capture_output=True, text=True, timeout=timeout)
    return p.returncode, p.stdout + p.stderr


def docker_logs(name, timeout=60):
    rc, out = run(["docker", "logs", name], timeout=timeout)
    return ANSI.sub("", out)


def write_evidence(fname, lines):
    text = "\n".join(lines)
    for key in ("FORAY_DB_PASSWORD", "MYSQL_ROOT_PASSWORD", "FORAY_REDIS_PASSWORD"):
        val = os.environ.get(key)
        if val:
            text = text.replace(val, "[REDACTED]")
    text = re.sub(r"(?i)(Bearer\s+)[A-Za-z0-9._~+/=-]+", r"\1[REDACTED]", text)
    text = re.sub(r'(?i)("(?:password|passwd|token|secret|authorization)"\s*:\s*")[^"]*', r'\1[REDACTED]', text)
    path = os.path.join(EVIDENCE, fname)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text + "\n")


def filter_log(text, patterns):
    keep = []
    for line in text.splitlines():
        if any(p in line for p in patterns):
            keep.append(line[:1000])
    return keep[:300]


def wait_until(fn, timeout=90, interval=2):
    end = time.time() + timeout
    while time.time() < end:
        try:
            v = fn()
        except Exception:
            v = None
        if v:
            return v
        time.sleep(interval)
    return None


def container_status(name):
    rc, out = run(["docker", "inspect", "-f", "{{.State.Status}}", name])
    return out.strip() if rc == 0 else "missing"


def container_exit(name):
    rc, out = run(["docker", "inspect", "-f", "{{.State.ExitCode}}", name])
    return out.strip() if rc == 0 else "?"


def wait_healthy(cid, timeout=120):
    end = time.time() + timeout
    status = "?"
    while time.time() < end:
        rc, out = run(["docker", "inspect", "-f", "{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}", cid])
        status = out.strip()
        if status in ("healthy", "none"):
            return True
        time.sleep(3)
    print("main server health after unpause:", status)
    return False


def main():
    require_qa_targets()
    rc, out = run(["docker", "compose", "-p", PROJECT, "--env-file", ENV_FILE, "ps", "-q", "server"])
    cid = out.strip().splitlines()[0] if out.strip() else ""
    if not cid:
        check("scheduler: main server container exists", False, out)
        return save_results("results_scheduler.json") or 1
    rc, out = run(["docker", "inspect", "-f", "{{.Config.Image}}", cid])
    image = out.strip()
    rc, out = run(["docker", "inspect", "-f", "{{json .NetworkSettings.Networks}}", cid])
    networks = json.loads(out.strip())
    network = sorted(networks.keys())[0]
    check("scheduler: resolved main image/network", bool(image and network), "image=%s network=%s" % (image, network))

    # ---- baseline IDs for cleanup ----
    base_sum = int(one("SELECT COALESCE(MAX(id),0) FROM foray_attendance_weekly_summary") or 0)
    base_day = int(one("SELECT COALESCE(MAX(id),0) FROM foray_attendance_day_row") or 0)
    base_log = int(one("SELECT COALESCE(MAX(id),0) FROM foray_attendance_settlement_log") or 0)
    base_punch = int(one("SELECT COALESCE(MAX(id),0) FROM foray_attendance_punch") or 0)
    base_leave = int(one("SELECT COALESCE(MAX(id),0) FROM foray_attendance_leave") or 0)
    base_rem = int(one("SELECT COALESCE(MAX(id),0) FROM foray_schedule_reminder") or 0)
    base_msg = int(one("SELECT COALESCE(MAX(id),0) FROM system_notify_message") or 0)
    base_cnt = (one("SELECT COUNT(*) FROM foray_attendance_weekly_summary"),
                one("SELECT COUNT(*) FROM foray_attendance_punch"),
                one("SELECT COUNT(*) FROM foray_attendance_leave"),
                one("SELECT COUNT(*) FROM foray_attendance_settlement_log"))

    w7 = dstr(W - timedelta(days=7))
    w14 = dstr(W - timedelta(days=14))

    # ---- 1) mutex: both schedulers enabled must fail startup ----
    mutex_name = "qa-mutex-%d" % os.getpid()
    run(["docker", "rm", "-f", mutex_name])
    rc, out = run(["docker", "run", "-d", "--name", mutex_name, "--network", network,
                   "--env-file", ENV_FILE,
                   "-e", "FORAY_DB_HOST=mysql", "-e", "FORAY_DB_PORT=3306",
                   "-e", "FORAY_REDIS_HOST=redis", "-e", "FORAY_REDIS_PORT=6379", "-e", "FORAY_REDIS_DATABASE=0",
                   "-e", "FORAY_SECURITY_MOCK_ENABLE=false",
                   "-e", "FORAY_XXL_JOB_ENABLED=true", "-e", "FORAY_IN_PROCESS_JOB_ENABLED=true",
                   image], timeout=60)
    mutex_log = ""
    if rc != 0:
        check("mutex: container started", False, out[-500:])
        write_evidence("mutex.log", ["docker run failed: " + out[-1000:]])
    else:
        end = time.time() + 240
        status = "running"
        while time.time() < end:
            status = container_status(mutex_name)
            if status in ("exited", "dead"):
                break
            time.sleep(3)
        mutex_log = docker_logs(mutex_name)
        code = container_exit(mutex_name)
        check("mutex: both scheduler sources enabled -> startup fails",
              status in ("exited", "dead") and code not in ("0", "?"),
              "status=%s exit=%s" % (status, code))
        check("mutex: failure is ForayJobSchedulerModeValidator conflict",
              "调度源" in mutex_log and "冲突" in mutex_log,
              "|".join(filter_log(mutex_log, ["调度源", "ForayJobSchedulerModeValidator", "IllegalStateException"]))[:800])
        write_evidence("mutex.log", filter_log(mutex_log, ["调度源", "ForayJobSchedulerModeValidator", "IllegalStateException", "APPLICATION FAILED TO START", "ERROR"]) or mutex_log.splitlines()[-80:])
        run(["docker", "rm", "-f", mutex_name])

    # ---- 2) short-cron isolated server with main paused ----
    short_name = "qa-sched-%d" % os.getpid()
    paused = False
    short_started = False
    cleanup_done = False
    try:
        rc, out = run(["docker", "pause", cid])
        paused = rc == 0
        check("scheduler: main server paused so only short-cron instance claims jobs", paused, out[-300:])

        # compensation fixture: 9004 has punches in W-14 but no version
        sql("INSERT INTO foray_attendance_punch(id,user_id,punch_time,punch_type,source,device_id,client_request_id,corrected_from_id,correction_note,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES "
            "(%d,9004,'%s 09:00:00',1,1,NULL,'qa-comp-in',NULL,NULL,0,'qa',NOW(),'qa',NOW(),0,1),"
            "(%d,9004,'%s 18:00:00',2,1,NULL,'qa-comp-out',NULL,NULL,0,'qa',NOW(),'qa',NOW(),0,1)" % (base_punch + 1, w14, base_punch + 2, w14))
        # due reminder for a valid schedule whose participant is 9001
        rid = base_rem + 1
        sql("INSERT INTO foray_schedule_reminder(id,schedule_id,advance_minutes,trigger_time,status,retry_count,sequence_key,creator,create_time,updater,update_time,deleted,tenant_id) "
            "VALUES (%d,22020,0,NOW() - INTERVAL 1 MINUTE,0,0,'qa-rem-%d','qa',NOW(),'qa',NOW(),0,1)" % (rid, os.getpid()))

        run(["docker", "rm", "-f", short_name])
        rc, out = run(["docker", "run", "-d", "--name", short_name, "--network", network,
                       "--env-file", ENV_FILE,
                       "-e", "FORAY_DB_HOST=mysql", "-e", "FORAY_DB_PORT=3306",
                       "-e", "FORAY_REDIS_HOST=redis", "-e", "FORAY_REDIS_PORT=6379", "-e", "FORAY_REDIS_DATABASE=0",
                       "-e", "FORAY_SECURITY_MOCK_ENABLE=false",
                       "-e", "FORAY_XXL_JOB_ENABLED=false", "-e", "FORAY_IN_PROCESS_JOB_ENABLED=true",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_REMINDER_CRON=*/2 * * * * ?",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_NORMAL_SETTLE_CRON=*/2 * * * * ?",
                       "-e", "FORAY_SCHEDULER_IN_PROCESS_COMPENSATION_CRON=*/10 * * * * ?",
                       "-e", "FORAY_NORMAL_SETTLE_CRON=*/2 * * * * ?",
                       "-e", "FORAY_COMPENSATION_CRON=*/10 * * * * ?",
                       image], timeout=60)
        short_started = rc == 0
        check("scheduler: short-cron server container started", short_started, out[-300:] if rc != 0 else short_name)

        logs = ""
        if short_started:
            end = time.time() + 240
            while time.time() < end:
                logs = docker_logs(short_name)
                if "ForayInProcessJobScheduler][已启用" in logs:
                    break
                if container_status(short_name) in ("exited", "dead"):
                    break
                time.sleep(3)
            check("scheduler: in-process scheduler started with short crons",
                  "ForayInProcessJobScheduler][已启用" in logs and "提醒 cron=*/2" in logs and "NORMAL 周结算 cron=*/2" in logs and "COMPENSATION 漏算补偿 cron=*/10" in logs,
                  "|".join(filter_log(logs, ["ForayInProcessJobScheduler"]))[:800])

            # reminder due -> sent status=2
            rem_status = wait_until(lambda: one("SELECT status FROM foray_schedule_reminder WHERE id=%d" % rid) if one("SELECT status FROM foray_schedule_reminder WHERE id=%d" % rid) == "2" else None, timeout=40)
            logs = docker_logs(short_name)
            check("scheduler: due reminder claimed and sent (status=2)", rem_status == "2",
                  "status=%s last_error=%s" % (one("SELECT status FROM foray_schedule_reminder WHERE id=%d" % rid), one("SELECT COALESCE(last_error,'') FROM foray_schedule_reminder WHERE id=%d" % rid)))
            check("scheduler: reminder job log proves minute-level handler execution", "runReminder" in logs,
                  "|".join(filter_log(logs, ["runReminder", "提醒任务"]))[:800])

            # NORMAL: W-7 for 9003, created once then reused
            v7 = wait_until(lambda: one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=9003 AND week_start_date='%s' AND deleted=0" % w7) == "1" and
                            one("SELECT calculation_version FROM foray_attendance_weekly_summary WHERE user_id=9003 AND week_start_date='%s' AND deleted=0" % w7) == "1", timeout=50)
            logs = docker_logs(short_name)
            check("scheduler: NORMAL job created 9003 W-7 v1", v7 is True,
                  "count=%s versions=%s" % (one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=9003 AND week_start_date='%s' AND deleted=0" % w7),
                                            one("SELECT GROUP_CONCAT(calculation_version) FROM foray_attendance_weekly_summary WHERE user_id=9003 AND week_start_date='%s' AND deleted=0" % w7)))
            both_logs = wait_until(lambda: (lambda s: s if ("normalSettle" in s and "新增版本 1" in s and "复用" in s) else None)(docker_logs(short_name)), timeout=20)
            logs = docker_logs(short_name)
            check("scheduler: NORMAL log shows created version then reused (idempotent)",
                  both_logs is not None,
                  "|".join(filter_log(logs, ["normalSettle"]))[:1000])
            # after another normal run, still exactly one version
            time.sleep(8)
            check("scheduler: NORMAL replay keeps exactly 1 version for 9003 W-7",
                  one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=9003 AND week_start_date='%s' AND deleted=0" % w7) == "1")

            # COMPENSATION: 9004 W-14 missing version gets created, then candidate drains
            v14 = wait_until(lambda: one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=9004 AND week_start_date='%s' AND deleted=0" % w14) == "1", timeout=70)
            logs = docker_logs(short_name)
            check("scheduler: COMPENSATION job created missing 9004 W-14 version", v14 is True,
                  "count=%s source=%s" % (one("SELECT COUNT(*) FROM foray_attendance_weekly_summary WHERE user_id=9004 AND week_start_date='%s' AND deleted=0" % w14),
                                         one("SELECT GROUP_CONCAT(settlement_source) FROM foray_attendance_weekly_summary WHERE user_id=9004 AND week_start_date='%s' AND deleted=0" % w14)))
            check("scheduler: COMPENSATION log shows scene 2 and bounded drains",
                  "场景(COMPENSATION=2)" in logs and "漏算补偿完成" in logs and "剩余未处理" in logs,
                  "|".join(filter_log(logs, ["compensation"]))[:1000])
            drained = wait_until(lambda: "候选用户周 0" in docker_logs(short_name), timeout=40)
            logs = docker_logs(short_name)
            check("scheduler: COMPENSATION candidates drain to 0 (bounded batches)", drained is True,
                  "|".join(filter_log(logs, ["compensation"]))[-4:][:800])
            # total summaries after both jobs: baseline + 2; wait a cycle and assert unchanged
            time.sleep(12)
            after = one("SELECT COUNT(*) FROM foray_attendance_weekly_summary")
            check("scheduler: repeated runs create no extra versions (baseline+2)", after == str(int(base_cnt[0]) + 2), "before=%s after=%s" % (base_cnt[0], after))
            write_evidence("scheduler.log", filter_log(logs, ["ForayInProcessJobScheduler", "normalSettle", "compensation", "runReminder", "提醒任务", "调度源", "ERROR", "Exception"]))
    finally:
        if short_started:
            run(["docker", "rm", "-f", short_name])
        # restore fixture baseline (even on failure)
        try:
            sql("DELETE FROM foray_attendance_day_row WHERE summary_id > %d" % base_sum)
            sql("DELETE FROM foray_attendance_weekly_summary WHERE id > %d" % base_sum)
            sql("DELETE FROM foray_attendance_settlement_log WHERE id > %d" % base_log)
            sql("DELETE FROM foray_attendance_punch WHERE id > %d" % base_punch)
            sql("DELETE FROM foray_attendance_leave WHERE id > %d" % base_leave)
            sql("DELETE FROM foray_schedule_reminder WHERE id > %d" % base_rem)
            sql("DELETE FROM system_notify_message WHERE id > %d" % base_msg)
            cleanup_done = True
        except Exception as e:
            print("cleanup during finally failed:", err_brief(e))
        if paused:
            rc, out = run(["docker", "unpause", cid])
            if rc != 0:
                print("unpause failed:", out[-500:])
            okh = wait_healthy(cid)
            check("scheduler: main server unpaused and healthy", rc == 0 and okh, "unpause_rc=%s" % rc)

    after_cnt = (one("SELECT COUNT(*) FROM foray_attendance_weekly_summary"),
                 one("SELECT COUNT(*) FROM foray_attendance_punch"),
                 one("SELECT COUNT(*) FROM foray_attendance_leave"),
                 one("SELECT COUNT(*) FROM foray_attendance_settlement_log"))
    check("scheduler: cleanup restores fixture baseline (summary/punch/leave/log counts)",
          cleanup_done and after_cnt == base_cnt, "before=%s after=%s" % (base_cnt, after_cnt))
    return save_results("results_scheduler.json")


if __name__ == "__main__":
    try:
        nfail = main()
    except Exception as e:
        print("ERROR:", err_brief(e))
        try:
            save_results("results_scheduler.json")
        except Exception:
            pass
        nfail = 1
    sys.exit(1 if nfail else 0)
