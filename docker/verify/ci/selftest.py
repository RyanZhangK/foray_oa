#!/usr/bin/env python3
"""Fail-closed tests: temp dirs, synthetic records, no host Docker, writes or network."""
from copy import deepcopy
from itertools import product
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

import evidence
import plan

SHA = "1" * 40
BASE = "2" * 40
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]


def raw(status, name, before="100644", after="100644"):
    return f":{before} {after} {BASE} {SHA} {status}\0{name}\0".encode()


class Routing(unittest.TestCase):
    def test_path_matrix(self):
        docs = raw("M", "docs/check.md")
        front = raw("M", "foray-ui/tests/interaction.test.mjs")
        back = raw("M", next(p for p in plan.BACKEND if p.endswith("ForayScheduleDateTimeParamTest.java")))
        for content, mode in [(docs, "docs"), (front + docs, "frontend"), (back, "backend"), (front + back, "both"),
                              (raw("A", "README.md", "000000"), "docs"), (b"", "full"), (b"M\0unknown\0", "full"),
                              (raw("D", "README.md") + raw("A", "docs/renamed.md", "000000"), "full"),
                              (raw("M", "README.md", after="100755"), "full"), (raw("T", "README.md"), "full"),
                              (raw("M", "docs/../notes.md"), "full"), (raw("M", "docs/.gate.md"), "full"),
                              (raw("M", "docs/test.md").rstrip(b"\0"), "full")]:
            with self.subTest(content=content):
                self.assertEqual(plan.classify(content)[0], mode)
        for path in ("README.md.old", "unknown", "docs/assets/screenshot.png", "sql/mysql/oa-10-up.sql", "docker/verify/qa/run.sh",
                     "pom.xml", "foray-server/pom.xml", "docker-compose.yml", ".github/workflows/release-verify.yml",
                     "foray-ui/package-lock.json", "foray-ui/src/router/index.ts", "foray-ui/src/styles/theme.scss",
                     "yudao-module-foray-attendance/server/src/main/resources/permissions.sql"):
            self.assertEqual(plan.classify(raw("M", path))[0], "full", path)

    def test_actual_git_pr_push_and_fallback(self):
        with tempfile.TemporaryDirectory() as td:
            cwd = os.getcwd()
            try:
                os.chdir(td)
                plan.git("init", "-q", "-b", "master")
                plan.git("config", "user.email", "fixture@example.invalid")
                plan.git("config", "user.name", "fixture")
                plan.git("config", "commit.gpgsign", "false")
                Path("README.md").write_text("initial\n")
                plan.git("add", "README.md")
                plan.git("commit", "-qm", "base")
                base = plan.git("rev-parse", "HEAD").decode().strip()
                plan.git("switch", "-qc", "candidate")
                Path("README.md").write_text("change\n")
                plan.git("commit", "-qam", "docs")
                head = plan.git("rev-parse", "HEAD").decode().strip()
                plan.git("switch", "-q", "master")
                plan.git("merge", "--no-ff", "-qm", "fixture PR", "candidate")
                merged = plan.git("rev-parse", "HEAD").decode().strip()
                pr = {"action": "synchronize", "number": 1, "pull_request": {"base": {"sha": base, "ref": "master"}, "head": {"sha": head}}}
                ref = "refs/pull/1/merge"
                self.assertEqual(plan.make_plan("pull_request", ref, merged, pr)["mode"], "docs")
                pr["pull_request"]["base"]["sha"] = SHA
                self.assertEqual(plan.make_plan("pull_request", ref, merged, pr)["mode"], "full")
                pr["pull_request"]["head"]["sha"] = SHA
                with self.assertRaises(ValueError):
                    plan.make_plan("pull_request", ref, merged, pr)
                self.assertEqual(plan.make_plan("workflow_dispatch", "refs/heads/candidate", merged, {})["mode"], "full")
                for branch, mode in [("master", "docs"), ("develop", "docs"), ("verify/phase35-ci", "full"), ("verify-old", "full")]:
                    ref = "refs/heads/" + branch
                    push = {"ref": ref, "before": base, "after": merged, "deleted": False, "forced": False, "created": False}
                    self.assertEqual(plan.make_plan("push", ref, merged, push)["mode"], mode)
                    for mutation in ({"before": SHA}, {"forced": True}, {"created": True}):
                        self.assertEqual(plan.make_plan("push", ref, merged, push | mutation)["mode"], "full")
                    with self.assertRaises(ValueError):
                        plan.make_plan("push", ref, merged, push | {"deleted": True})
                with self.assertRaises(ValueError):
                    plan.make_plan("push", "refs/heads/feature/not-watched", merged, {})
            finally:
                os.chdir(cwd)

    def test_every_wrong_job_conclusion(self):
        for mode, required in plan.REQUIRE.items():
            ctx = (SHA, "pull_request", "refs/pull/1/merge")
            report = dict(mode=mode, required=sorted(required), reason="fixture", changed=1, sha=SHA, tree=BASE,
                          event=ctx[1], ref=ctx[2], head=SHA, base=BASE)
            actual = {name: {"result": "success" if name in required else "skipped"} for name in plan.JOBS}
            self.assertEqual(plan.gate(report, actual, *ctx), mode)
            for name, result in product(plan.JOBS, ("success", "failure", "cancelled", "skipped", "neutral", None)):
                if actual[name]["result"] == result:
                    continue
                with self.subTest(mode=mode, job=name, result=result), self.assertRaises(ValueError):
                    plan.gate(report, actual | {name: {"result": result}}, *ctx)
            for bad in ({}, actual | {"rogue": {"result": "success"}}):
                with self.assertRaises(ValueError):
                    plan.gate(report, bad, *ctx)
            for fields in ({"required": []}, {"sha": BASE}, {"changed": "1"}, {"event": "push"}):
                with self.assertRaises(ValueError):
                    plan.gate(report | fields, actual, *ctx)
            if mode != "full":
                for event, ref in (("push", "refs/heads/verify/phase35"), ("workflow_dispatch", "refs/heads/candidate")):
                    with self.assertRaises(ValueError):
                        plan.gate(report | {"event": event, "ref": ref}, actual, SHA, event, ref)


class Evidence(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_mysql_missing_zero_partial_skipped_and_other_report_failures(self):
        reports = self.root / "reports"
        expected = evidence.java_suites(ROOT, True)
        ordinary_report = [(f"{evidence.OWN}ci.Test", {"case1"}), (f"{evidence.OWN}ci.FundItGuardTest", {"guard1"})]
        db = f"{evidence.OWN}ci.FundMysqlConcurrencyTest"
        expected_cases = sorted(next(names for cls, names in expected.items() if cls.endswith(".FundMysqlConcurrencyTest")))

        def xml(module, suite, cases, skipped=0):
            p = reports / module / "target/surefire-reports" / f"TEST-{suite}.xml"
            p.parent.mkdir(parents=True, exist_ok=True)
            root = ET.Element("testsuite", name=suite, tests=str(len(cases)), skipped=str(skipped), failures="0", errors="0")
            for i, case in enumerate(cases):
                node = ET.SubElement(root, "testcase", classname=suite, name=case)
                if i < skipped:
                    ET.SubElement(node, "skipped")
            ET.ElementTree(root).write(p)
            return p

        for suite, names in ordinary_report:
            xml("ordinary", suite, names)
        for mod in ("yudao-module-system", "yudao-module-infra", "yudao-module-bpm", "foray-server"):
            xml(mod, "fixture.OtherTests", ["ok"])
        ordinary = dict(ordinary_report)
        full = ordinary | {db: set(expected_cases)}
        with patch.object(evidence, "java_suites", side_effect=lambda _source, full_run: full if full_run else ordinary):
            self.assertEqual(evidence.junit(reports, ROOT, False)["foray_cases"], 2)
            with self.assertRaises(ValueError):
                evidence.junit(reports, ROOT, True)
            for names, skipped in [([], 0), (expected_cases[:-1], 0), (expected_cases, 1), (expected_cases + expected_cases[:1], 0)]:
                xml("foray-db", db, names, skipped)
                with self.assertRaises(ValueError):
                    evidence.junit(reports, ROOT, True)
            db_xml = xml("foray-db", db, expected_cases)
            self.assertEqual(evidence.junit(reports, ROOT, True)["foray_cases"], 2 + len(expected_cases))
            db_xml.write_text("<malformed>")
            with self.assertRaises(ET.ParseError):
                evidence.junit(reports, ROOT, True)

    def test_tap(self):
        src = self.root / "suite.mjs"
        log = self.root / "tap"
        src.write_text("test('one', () => {});\ntest('two', () => {});\n")
        valid = "ok 1 - one\nok 2 - two\n1..2\n# tests 2\n# pass 2\n# fail 0\n# cancelled 0\n# skipped 0\n# todo 0\n"
        log.write_text(valid)
        self.assertEqual(evidence.node_tap(log, src)["passed"], 2)
        for text in ("", valid.replace("ok 2 - two", "not ok 2 - two"), valid.replace("# skipped 0", "# skipped 1"),
                     valid.replace("ok 2 - two", "ok 2 - two # SKIP"), valid.replace("ok 2 - two\n", "")):
            log.write_text(text)
            with self.assertRaises(ValueError):
                evidence.node_tap(log, src)

    def test_artifact_identity_tamper_missing_and_cross_attempt(self):
        sealed = self.root / "sealed"
        dist = sealed / "dist"
        dist.mkdir(parents=True)
        member = dist / "index.html"
        member.write_text("fixture")
        (dist / "asset.js").write_text("fixture asset")
        tools = self.root / "tools"
        tools.write_text("fixture node")
        i = dict(sha=SHA, run_id="11", run_attempt="1", repository="example/fixture", ref="refs/heads/verify/fixture", event_name="push", tree=BASE)
        with patch.object(evidence, "identity", return_value=i):
            evidence.artifact("seal", "dist", sealed, tools)
            evidence.artifact("check", "dist", sealed, None)
            member.write_text("tampered")
            with self.assertRaises(ValueError):
                evidence.artifact("check", "dist", sealed, None)
            member.unlink()
            with self.assertRaises(ValueError):
                evidence.artifact("check", "dist", sealed, None)
            member.write_text("fixture")
            (dist / "link").symlink_to(member)
            with self.assertRaises(ValueError):
                evidence.artifact("check", "dist", sealed, None)
            (dist / "link").unlink()
        for other in ({"run_attempt": "2"}, {"sha": BASE}, {"repository": "other/repo"}, {"ref": "refs/pull/1/merge"}):
            with patch.object(evidence, "identity", return_value=i | other), self.assertRaises(ValueError):
                evidence.artifact("check", "dist", sealed, None)
        manifest = sealed / "manifest.json"
        m = json.loads(manifest.read_text())
        manifest.write_text(json.dumps(m | {"parameters": "foreign producer"}))
        with patch.object(evidence, "identity", return_value=i), self.assertRaises(ValueError):
            evidence.artifact("check", "dist", sealed, None)

    def test_index_missing_old_partial_malformed_skipped_and_errors(self):
        p = self.root / "acceptance-index.json"
        items = [{"id": x[0], "verdict": "pass", "checks": [{"status": "passed"}]} for x in evidence.catalog("ITEMS")]
        data = dict(sha=SHA, run_id="11", attempt="1", schema="phase3-acceptance-index/2.0", mode="hosted", errors=[], items=items,
                    summary={"passed": len(items), "failed": 0, "not_run": 0, "errors": 0},
                    sources=dict.fromkeys(("finance", "attendance", "browser", "auth"), True),
                    browser=dict(reportPresent=True, total=10, failed=0, sixViewports=evidence.catalog("SIX_VIEWPORTS"), skipped=1, informationalSkipped=1),
                    auth=dict(present=True, failed=0, total=10, groups=list(evidence.catalog("AUTH_REQUIRED"))))
        with patch.object(evidence, "identity", return_value=dict(sha=SHA, run_id="11", run_attempt="1")):
            with self.assertRaises(OSError):
                evidence.acceptance(p)
            p.write_text("not JSON")
            with self.assertRaises(ValueError):
                evidence.acceptance(p)
            p.write_text(json.dumps(data))
            self.assertEqual(evidence.acceptance(p), data["summary"])
            for key, value in (("sha", BASE), ("run_id", "12"), ("attempt", "2"), ("errors", ["fake"]), ("items", []), ("mode", "local"),
                               ("auth", data["auth"] | {"groups": []}), ("browser", data["browser"] | {"skipped": 2}),
                               ("browser", data["browser"] | {"sixViewports": []})):
                p.write_text(json.dumps(data | {key: value}))
                with self.assertRaises(ValueError):
                    evidence.acceptance(p)
            for change in ({"checks": []}, {"checks": [{"status": "not_run"}]}, {"verdict": "failed"}):
                bad = deepcopy(data)
                bad["items"][0].update(change)
                p.write_text(json.dumps(bad))
                with self.assertRaises(ValueError):
                    evidence.acceptance(p)
            bad = data | {"items": items[:-1], "summary": data["summary"] | {"passed": len(items) - 1}}
            p.write_text(json.dumps(bad))
            with self.assertRaises(ValueError):
                evidence.acceptance(p)

    @staticmethod
    def health_fixture():
        current = dict(sha=SHA, run_id="11", run_attempt="1", ref="refs/heads/verify/fixture")
        project = "foray-verify-11-1"
        rows = [dict(service=service, project=project, id=f"{i:x}" * 64, status="running", running=True, health="healthy")
                for i, service in enumerate(("mysql", "redis", "server", "ui"), 1)]
        return dict(schema="foray-compose-health/1", identity=current, project=project, containers=rows)

    @staticmethod
    def bad_health(rows):
        mysql, redis, server, ui = rows
        other_ui = ui | {"id": "e" * 64}
        return {
            "duplicate UI missing server": [mysql, redis, ui, other_ui],
            "unknown instead of server": [mysql, redis, server | {"service": "unknown"}, ui],
            "duplicate UI plus unhealthy server": [mysql, redis, ui, other_ui, server | {"health": "unhealthy"}],
            "actual unhealthy server": [mysql, redis, server | {"health": "unhealthy"}, ui],
            "stopped server": [mysql, redis, server | {"status": "exited", "running": False}, ui],
            "different project": [mysql, redis, server | {"project": "foray-verify-33-1"}, ui],
            "same ID different service": [mysql, redis, server | {"id": ui["id"]}, ui],
            "missing health": [mysql, redis, {k: v for k, v in server.items() if k != "health"}, ui],
            "extra fields": [mysql, redis, server | {"env": "must not be disclosed"}, ui],
            "invalid ID": [mysql, redis, server | {"id": "0"}, ui],
            "absent record": [mysql, redis, ui],
        }

    def test_stack_capture_rejects_bad_inventory_and_only_requests_safe_fields(self):
        report = self.health_fixture()
        current, project, rows = (report[k] for k in ("identity", "project", "containers"))
        ids = "\n".join(row["id"] for row in rows) + "\n"

        def capture(inspected, listing=ids):
            with patch.object(evidence, "docker_query", side_effect=[listing, inspected]) as docker:
                result = evidence.capture_stack(current, "verify")
                self.assertEqual(docker.call_args_list[0].args,
                                 ("container", "ls", "--all", "--quiet", "--no-trunc", "--filter", f"label=com.docker.compose.project={project}"))
                self.assertEqual(docker.call_args_list[1].args, ("container", "inspect", "--format", evidence.HEALTH_FORMAT, *ids.splitlines()))
                self.assertNotIn(".Config.Env", evidence.HEALTH_FORMAT)
                return result

        def encode(records):
            return "\n".join(map(json.dumps, records)) + "\n"

        with patch.dict(os.environ, PROJECT=project, COMPOSE_PROJECT_NAME=project):
            self.assertEqual(capture(encode(rows)), report)
            for case, records in self.bad_health(rows).items():
                with self.subTest(case=case), self.assertRaises(ValueError):
                    capture(encode(records))
            for inspected, listing in ((encode(rows), ids + "e" * 64 + "\n"), (encode(rows), ids + ids.splitlines()[0] + "\n"),
                                       (encode(rows), ids.replace(rows[0]["id"], "f" * 64)), ("not JSON", ids),
                                       (encode(rows) + "\n", ids), (encode(rows).replace('"status":', '"status":"exited","status":', 1), ids)):
                with self.assertRaises(ValueError):
                    capture(inspected, listing)
        with patch.dict(os.environ, PROJECT="foray-verify-12-1", COMPOSE_PROJECT_NAME=project), patch.object(evidence, "docker_query") as docker:
            with self.assertRaises(ValueError):
                evidence.capture_stack(current, "verify")
            docker.assert_not_called()

    def test_release_records_missing_tampered_stale_or_unhealthy(self):
        prev, curr = ("sha256:" + digit * 64 for digit in ("3", "4"))
        health = self.health_fixture()
        ref = health["identity"]["ref"]
        record = {
            "version-manifest.txt": f"commit={SHA} ref={ref} run=11 attempt=1\ntimestamp=example baseline_sha={BASE} previous_image={prev}\n",
            "rollback-images.txt": f"baseline_sha={BASE}\nprevious_image_revision={BASE}\ncurrent_sha={SHA}\nnew_image_revision={SHA}\nprevious_image_id={prev}\nprevious_image_digest={prev}\nnew_image_id={curr}\nnew_image_digest={curr}\n",
            "container-health.json": json.dumps(health),
            "recovery-drill.log": "恢复核对通过\n迁移往返通过\n失败注入命中\n最终恢复通过\nDRILL_OK：pass\n",
            "rollback-drill.log": "回滚演练完成\n", "release-drill-console.log": "DRILL_OK：pass\n",
            "metadata-check.log": "fixture metadata\n", "schema.diff": "", "data.diff": "",
        }
        for file, content in record.items():
            (self.root / file).write_text(content, encoding="utf-8")
        with patch.object(evidence, "identity", return_value=health["identity"]), patch.dict(os.environ, BASELINE_SHA=BASE):
            self.assertEqual(set(evidence.release(self.root)["files"]), set(record))
            for file, original in record.items():
                path = self.root / file
                path.unlink()
                with self.subTest(missing=file), self.assertRaises(ValueError):
                    evidence.release(self.root)
                path.write_text(original, encoding="utf-8")
            for file, data in (("data.diff", "not identical"), ("version-manifest.txt", record["version-manifest.txt"].replace("attempt=1", "attempt=2")),
                               ("recovery-drill.log", "DRILL_OK：pass\n"), ("rollback-drill.log", "missing status"),
                               ("rollback-images.txt", record["rollback-images.txt"].replace(curr, prev)), ("metadata-check.log", "")):
                path = self.root / file
                path.write_text(data, encoding="utf-8")
                with self.subTest(tampered=file), self.assertRaises(ValueError):
                    evidence.release(self.root)
                path.write_text(record[file], encoding="utf-8")
            path = self.root / "container-health.json"
            for case, rows in self.bad_health(health["containers"]).items():
                path.write_text(json.dumps(health | {"containers": rows}), encoding="utf-8")
                with self.subTest(case=case), self.assertRaises(ValueError):
                    evidence.release(self.root)
            for invalid in ("malformed", json.dumps(health | {"identity": health["identity"] | {"run_attempt": "2"}}),
                            json.dumps(health | {"project": "foray-qa-11-1"}),
                            record["container-health.json"].replace('"health":', '"health":"unhealthy","health":', 1)):
                path.write_text(invalid, encoding="utf-8")
                with self.assertRaises(ValueError):
                    evidence.release(self.root)

    def test_stack_initialization_health_and_bad_environment(self):
        bin_dir = self.root / "bin"
        bin_dir.mkdir()
        calls = self.root / "calls"
        fake = bin_dir / "docker"
        fake.write_text('''#!/usr/bin/env bash
printf '%s %s\n' "$1" "${2:-}" >> "$FIXTURE_CALLS"
case "$MODE" in
  init) [[ "$*" != *'CREATE DATABASE'* ]];;
  health) [[ "$*" != *'SELECT 1'* ]];;
  compose_health) [[ "$*" != *'up -d'* ]];;
  success) exit 0;;
esac
''')
        fake.chmod(0o700)
        for name in ("sleep", "python3"):
            path = bin_dir / name
            path.write_text("#!/bin/sh\nexit 0\n")
            path.chmod(0o700)
        p = self.root / "docker" / "fetch-platform-schema.sh"
        p.parent.mkdir()
        p.write_text("exit 0\n")
        cmd = ["bash", str(HERE / "stack.sh")]
        env = os.environ | dict(PATH=str(bin_dir) + os.pathsep + os.environ["PATH"], MODE="success", FIXTURE_CALLS=str(calls),
                                GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted", GITHUB_RUN_ID="88", GITHUB_RUN_ATTEMPT="1",
                                RUNNER_TEMP=str(self.root), GITHUB_ENV=str(self.root / "github-env"), PROJECT="foray-qa-88-1",
                                ENV_FILE=str(self.root / ".env.qa"))
        def run(subcmd, **kw):
            return subprocess.run(cmd + [subcmd], cwd=self.root, env=env | kw, capture_output=True)
        for subcmd, inputs in (("database", {"MODE": "health"}), ("database", {"MODE": "init"}), ("start", {"RUNNER_ENVIRONMENT": "self-hosted"}),
                               ("start", {"PROJECT": "prod"}), ("start", {"ENV_FILE": str(self.root / ".env")}),
                               ("start", {"MODE": "compose_health"})):
            result = run(subcmd, **inputs)
            self.assertNotEqual(result.returncode, 0, result.stdout.decode())
        self.assertNotIn("FORAY_FUND_IT_DB=", (self.root / "github-env").read_text())
        Path(env["ENV_FILE"]).unlink()
        self.assertEqual(run("database").returncode, 0)
        self.assertEqual(run("start").returncode, 0)
        self.assertIn("FORAY_FUND_IT_DB=f6_it_88_1", (self.root / "github-env").read_text())
        self.assertIn("compose -p", calls.read_text())


if __name__ == "__main__":
    unittest.main(verbosity=2)
