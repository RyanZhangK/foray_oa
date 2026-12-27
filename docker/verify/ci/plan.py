#!/usr/bin/env python3
"""Foray CI event planner and stable required-check gate (no GitHub writes)."""
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys

SHA = re.compile(r"[0-9a-f]{40}")
VERIFY_REF = re.compile(r"refs/heads/verify(?:/|-)\S+")
STABLE = {"refs/heads/master", "refs/heads/develop"}
PR_BASE = re.compile(r"(?:master|develop|fix/issue-5-reliability|feat/issue-6-[^/]+)")
# Deliberately narrow: media assets and isolated mock tests, not routes, CSS,
# production backend code, application configuration, permissions or dependencies.
FRONTEND = re.compile(r"(?:foray-ui/public/[\w./-]+\.(?:png|webp|ico)|foray-ui/tests/interaction\.test\.mjs)", re.ASCII)
BACKEND = set()
for module, name in (
    ("attendance", "attendance/business/ForayAttendanceCalculatorTest.java"),
    ("procurement", "procurement/util/ForayProcurementAmountTest.java"),
    ("schedule", "schedule/controller/admin/schedule/ForayScheduleDateTimeParamTest.java"),
):
    root = "yudao-module-foray-" + module
    BACKEND.add(f"{root}/{root}-server/src/test/java/cn/iocoder/yudao/module/foray/{name}")
DOC = re.compile(r"(?:README\.md|CONTRIBUTING\.md|docs/(?:[\w.-]+/)*[\w.-]+\.md)", re.ASCII)
BASE = {"plan"}
REQUIRE = {
    "docs": BASE,
    "backend": BASE | {"backend"},
    "frontend": BASE | {"frontend"},
    "both": BASE | {"backend", "frontend"},
    "full": BASE | {"database", "frontend", "source_build", "images", "qa", "release"},
}
JOBS = set().union(*REQUIRE.values())


def git(*args):
    return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL)


def object_id(value):
    return isinstance(value, str) and SHA.fullmatch(value) and value != "0" * 40


def pr_ids(event):
    pr = event["pull_request"]
    base, head = pr["base"], pr["head"]
    if not PR_BASE.fullmatch(base["ref"]) or not object_id(base["sha"]) or not object_id(head["sha"]):
        raise ValueError("invalid PR base/head")
    return base["sha"], head["sha"]


def identity(event_name, ref, sha, event):
    if not object_id(sha) or git("rev-parse", "HEAD").decode().strip() != sha:
        raise ValueError("checkout differs from event SHA")
    if event_name == "pull_request":
        if ref != f"refs/pull/{event['number']}/merge" or event.get("action") not in {"opened", "reopened", "synchronize"}:
            raise ValueError("not an expected PR merge ref/action")
        base, head = pr_ids(event)
        parents = git("rev-list", "--parents", "-n1", sha).decode().strip().split()
        if len(parents) != 3 or parents[2] != head:
            raise ValueError("checkout is not the event PR merge of its head")
        return {"base": base, "head": head, "compare": base if parents[1] == base else ""}
    if event_name == "workflow_dispatch":
        return {"base": "", "head": sha, "compare": ""}
    if event_name == "push" and (ref in STABLE or VERIFY_REF.fullmatch(ref)):
        if event.get("deleted") is not False or event.get("after") != sha or event.get("ref") != ref:
            raise ValueError("deleted or inconsistent push identity")
        base = event.get("before")
        compare = base if event.get("forced") is False and event.get("created") is False and object_id(base) else ""
        return {"base": base if object_id(base) else "", "head": sha, "compare": compare}
    raise ValueError("unexpected event/ref")


def classify(diff):
    """NUL raw diff with --no-renames: a rename necessarily includes a D."""
    if not diff or not diff.endswith(b"\0"):
        return "full", 0, "empty or incomplete change set"
    fields = diff[:-1].split(b"\0")
    if len(fields) % 2:
        return "full", 0, "unknown change set format"
    scopes = set()
    count = len(fields) // 2
    for entry, raw in zip(fields[::2], fields[1::2]):
        change = re.fullmatch(rb":([0-7]{6}) ([0-7]{6}) ([\da-f]{40}) ([\da-f]{40}) ([AM])", entry)
        if not change or change[2] != b"100644" or change[1] != (b"000000" if change[5] == b"A" else b"100644"):
            return "full", count, "deletion/rename/type/mode or unsupported change"
        try:
            name = raw.decode("utf-8")
        except UnicodeError:
            return "full", count, "invalid path encoding"
        path = PurePosixPath(name)
        if path.as_posix() != name or any(part in {".", ".."} or part.startswith(".") for part in path.parts):
            return "full", count, "non-allowlisted path"
        if DOC.fullmatch(name):
            scopes.add("docs")
        elif FRONTEND.fullmatch(name):
            scopes.add("frontend")
        elif name in BACKEND:
            scopes.add("backend")
        else:
            return "full", count, "non-allowlisted path"
    scopes.discard("docs")
    return ("both" if len(scopes) == 2 else next(iter(scopes), "docs")), count, "allowlisted changes"


def make_plan(event_name, ref, sha, event):
    ids = identity(event_name, ref, sha, event)
    mode, count, reason = "full", 0, "dedicated verify or dispatch"
    if event_name != "workflow_dispatch" and not VERIFY_REF.fullmatch(ref):
        base = ids["compare"]
        if base:
            try:
                git("merge-base", "--is-ancestor", base, sha)
                diff = git("diff", "--raw", "--no-abbrev", "-z", "--no-ext-diff", "--no-renames", base, sha, "--")
                mode, count, reason = classify(diff)
            except subprocess.CalledProcessError:
                reason = "diff base unavailable or not an ancestor"
        else:
            reason = "no reliable diff base"
    return {"mode": mode, "required": sorted(REQUIRE[mode]), "reason": reason, "changed": count,
            "sha": sha, "tree": git("rev-parse", "HEAD^{tree}").decode().strip(), "event": event_name,
            "ref": ref, "head": ids["head"], "base": ids["base"]}


def gate(plan, needs, sha, event, ref):
    keys = {"mode", "required", "reason", "changed", "sha", "tree", "event", "ref", "head", "base"}
    if not isinstance(plan, dict) or set(plan) != keys:
        raise ValueError("missing or malformed plan")
    mode = plan["mode"]
    if (not isinstance(mode, str) or mode not in REQUIRE or not object_id(sha) or plan["sha"] != sha
            or not object_id(plan["tree"]) or not object_id(plan["head"]) or plan["event"] != event
            or plan["ref"] != ref or (plan["base"] != "" and not object_id(plan["base"]))
            or type(plan["changed"]) is not int or plan["changed"] < 0
            or not isinstance(plan["reason"], str) or not plan["reason"]):
        raise ValueError("invalid plan mode or identity")
    if plan["required"] != sorted(REQUIRE[mode]) or not isinstance(needs, dict) or set(needs) != JOBS:
        raise ValueError("invalid planned or actual job set")
    if (event == "workflow_dispatch" or VERIFY_REF.fullmatch(ref)) and mode != "full":
        raise ValueError("verify/dispatch cannot take a fast route")
    for job in sorted(JOBS):
        expected = "success" if job in REQUIRE[mode] else "skipped"
        actual = needs[job].get("result") if isinstance(needs[job], dict) else None
        if actual != expected:
            raise ValueError(f"{job}: expected {expected}, got {actual!r}")
    return mode


def main():
    sha, event, ref = (os.environ[k] for k in ("GITHUB_SHA", "GITHUB_EVENT_NAME", "GITHUB_REF"))
    if sys.argv[1:] == ["route"]:
        contents = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        plan = make_plan(event, ref, sha, contents)
        print(json.dumps(plan, ensure_ascii=False, indent=2))
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as out:
            print("plan=" + json.dumps(plan, separators=(",", ":")), file=out)
            print("mode=" + plan["mode"], file=out)
    elif sys.argv[1:] == ["gate"]:
        plan, needs = (json.loads(os.environ[k]) for k in ("CI_PLAN", "CI_NEEDS"))
        contents = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        if plan != make_plan(event, ref, sha, contents):
            raise ValueError("plan does not match this checkout, event, and current policy")
        mode = gate(plan, needs, sha, event, ref)
        summary = f"Foray CI: {mode}; {plan['reason']}; {plan['changed']} changes; checkout {sha}; tree {plan['tree']}"
        print(summary)
        print("必跑：" + ", ".join(plan["required"]))
        print("有计划 N/A：" + ", ".join(sorted(JOBS - REQUIRE[mode])))
        with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a") as out:
            print(summary, file=out)
            print(f"\n必跑：{', '.join(plan['required'])}；有计划 N/A：{', '.join(sorted(JOBS - REQUIRE[mode])) or '无'}", file=out)
    else:
        raise ValueError("use route or gate")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(f"Foray CI rejected: {exc}")
