#!/usr/bin/env python3
"""Fail-closed tests: temp dirs, synthetic records, no host Docker, writes or network."""
from copy import deepcopy
from itertools import product
import json
import os
from pathlib import Path
import subprocess
import tempfile
import shutil
import sys
import stat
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


class QALifecycle(unittest.TestCase):
    # Run the real parent entrypoint in a synthetic filesystem. Neither Docker,
    # HTTP, nor any real migration/fixture/browser command is reachable here.
    before = ['oa_migrations'] + [f'{oa}:before' for oa in ('oa08', 'oa10', 'oa11a', 'oa11b', 'oa15', 'oa18')]
    after = ['oa08:after', 'oa09', 'oa10:after', 'oa11b:after', 'oa15:after', 'oa18:after', 'oa11a:after']
    healthy = ['health:mysql', 'health:redis', 'health:server', 'health:ui', 'health:http-api', 'health:http-ui', 'health:bpm']

    def run_qa(self, *, ref='main', oa=None, phase3=None, fail_at='', ready='fresh', stale=False,
               env_name='.env.qa', symlink=None, config='', **overrides):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            qa = root / 'docker/verify/qa'
            qa.mkdir(parents=True)
            for filename in ('run.sh', 'attachment_env.sh'):
                shutil.copyfile(ROOT / 'docker/verify/qa' / filename, qa / filename)
            shutil.copyfile(ROOT / 'docker/verify/guard.sh', qa.parent / 'guard.sh')
            (root / 'docker-compose.yml').touch()
            bindir = root / 'bin'
            bindir.mkdir()
            calls = root / 'calls'
            calls.touch()
            flag = root / 'ready'
            old_flag = root / 'old-ready'
            old_flag.touch()
            if stale:
                flag.touch()
            env_file = root / env_name
            if symlink:
                env_file.symlink_to(root / symlink)
            env_file.write_text(config)
            env = dict(PATH=f'{bindir}:{os.defpath}', HOME=td, CALLS=str(calls), FAIL_AT=fail_at,
                       READY=ready, OLD_FLAG=str(old_flag), QA_READY_FLAG=str(flag),
                       ENV_FILE=str(env_file), GITHUB_REF_NAME=ref, GITHUB_ACTIONS='true',
                       RUNNER_ENVIRONMENT='github-hosted', GITHUB_RUN_ID='88', GITHUB_RUN_ATTEMPT='2',
                       PROJECT='foray-qa-88-2') | overrides
            if oa is not None:
                env['OA_QA'] = oa
            if phase3 is not None:
                env['QA_PHASE3'] = phase3

            def fixture(p, body):
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_text('#!/bin/bash\nset -eu\n' + body)
                p.chmod(0o700)

            fixture(bindir / 'docker', r'''
case "$1" in
  compose)
    for arg in "$@"; do
      case "$arg" in
        ps) svc=${!#}; echo "health:$svc" >> "$CALLS"; echo "$svc"; exit ;;
        exec) echo health:bpm >> "$CALLS"; echo 1; exit ;;
        logs) exit ;;
      esac
    done ;;
  inspect) echo healthy; exit ;;
esac
exit 31
''')
            fixture(bindir / 'curl', r'''
case "${!#}" in
  */actuator/health) echo health:http-api >> "$CALLS"; echo '"status":"UP"' > "$4" ;;
  */) echo health:http-ui >> "$CALLS"; echo 'Foray OA' > "$4" ;;
  *) exit 32 ;;
esac
printf 200
''')
            # Only the loopback parser may use real Python; all OA commands are replaced.
            fixture(bindir / 'python3', r'''
if [[ "$1" == - && "$2" != '' ]]; then exec "$REAL_PYTHON" "$@"; fi
if [[ "$1" == -B ]]; then
  [[ "$2" == */attachment_db.py && "$3" == entry-env && "$ENV_FILE" == "$HOME/.env.qa" && ! -L "$ENV_FILE" && ! -s "$ENV_FILE" && "$PROJECT" == foray-qa-88-2 && "$GITHUB_ACTIONS" == true && "$RUNNER_ENVIRONMENT" == github-hosted && "$GITHUB_RUN_ID" == 88 && "$GITHUB_RUN_ATTEMPT" == 2 && -z ${FORAY_API_URL+x}${FORAY_UI_URL+x} ]] || exit 40
  printf '%s\n' 'export FORAY_SERVER_PORT=48080 FORAY_HTTP_PORT=18080 FORAY_DB_NAME=foray_oa FORAY_API_URL=http://127.0.0.1:48080 FORAY_UI_URL=http://127.0.0.1:18080'
  exit
fi
name=${1##*/}; name=${name%.py}; name=${name}${2:+:$2}
printf '%s\n' "$name" >> "$CALLS"
[[ $name != "$FAIL_AT" ]]
''')
            env['REAL_PYTHON'] = sys.executable
            fixture(qa / 'api/run.sh', r'''
echo api >> "$CALLS"
[[ $EVIDENCE_DIR == "$HOME/artifacts/qa" && $QA_EVIDENCE_DIR == "$EVIDENCE_DIR/api" ]] || exit 38
case "$READY" in
  fresh) touch "$QA_READY_FLAG" ;;
  symlink) ln -s "$OLD_FLAG" "$QA_READY_FLAG" ;;
esac
[[ api != "$FAIL_AT" ]]
''')
            for stage in ('browser', 'phase3'):
                flag = 'OA_QA' if stage == 'browser' else 'QA_PHASE3'
                fixture(qa / f'{stage}/run.sh', f'''
                    echo "{stage}:${flag}" >> "$CALLS"
                    [[ $EVIDENCE_DIR == "$HOME/artifacts/qa" && $QA_EVIDENCE_DIR == "$EVIDENCE_DIR/{stage}" ]] || exit 38
                    [[ {stage} != "$FAIL_AT" ]] || exit 37
                ''')
            result = subprocess.run(['/bin/bash', str(qa / 'run.sh')], cwd=root, env=env, text=True,
                                    capture_output=True, timeout=10)
            return result, calls.read_text().splitlines()

    def test_qa_routes(self):
        for ref, oa, phase3, expected_oa, expected_phase3 in (
            ('verify/issue-5-fixture', 'false', 'false', False, False),
            ('main', 'false', 'false', False, False),
            ('main', None, None, False, False),
            ('verify/issue-6-fixture', 'false', 'false', True, False),
            ('verify/issue-7-fixture', 'true', 'true', True, True),
            ('verify/issue-7-fixture', None, None, True, False),
            ('verify/phase35-fixture', 'true', 'true', True, True),
            ('dispatch-branch', 'true', 'true', True, True),
            ('5/merge', 'true', 'true', True, True),
        ):
            with self.subTest(ref=ref, oa=oa, phase3=phase3):
                result, actual = self.run_qa(ref=ref, oa=oa, phase3=phase3)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertEqual(result.stderr, '', result.stdout + result.stderr)
                self.assertEqual(actual, self.healthy + ['api'] + (self.before if expected_oa else [])
                                 + [f'browser:{str(expected_oa).lower()}'] + (['phase3:true'] if expected_phase3 else [])
                                 + (self.after if expected_oa else []))
        self.assertNotIn('qa', plan.REQUIRE['docs'])
        for mode in ('frontend', 'backend', 'both'):
            self.assertNotIn('qa', plan.REQUIRE[mode])

    def test_qa_rejects_unsafe_or_overridden_controls_before_stack_access(self):
        for kwargs in (
            {'oa': 'TRUE'}, {'oa': ''}, {'phase3': '1'},
            {'oa': 'true', 'PROJECT': 'foray-qa-88-1'}, {'oa': 'true', 'PROJECT': 'foray-verify-other'},
            {'oa': 'true', 'GITHUB_RUN_ID': ''}, {'oa': 'true', 'GITHUB_ACTIONS': 'false'},
            {'oa': 'true', 'RUNNER_ENVIRONMENT': 'self-hosted'},
            {'FORAY_API_URL': 'https://example.invalid'}, {'FORAY_UI_URL': 'https://example.invalid'},
            {'env_name': '.env'}, {'env_name': '.env.nas'}, {'symlink': '.env'}, {'symlink': '.env.nas'},
            {'config': 'OA_QA=true\n'}, {'config': 'QA_PHASE3=true\n'},
            {'config': 'GITHUB_REF_NAME=verify/issue-7-injected\n'},
            {'config': 'GITHUB_RUN_ATTEMPT=1\n'}, {'config': 'RUNNER_ENVIRONMENT=self-hosted\n'},
            {'config': 'COMPOSE_PROJECT_NAME=foray-qa-other\n'}, {'config': 'PROJECT=foray-qa-other\n'},
            {'config': 'QA_READY_FLAG=$OLD_FLAG\n'},
        ):
            with self.subTest(kwargs=kwargs):
                result, actual = self.run_qa(**kwargs)
                self.assertNotEqual(result.returncode, 0, result.stdout)
                self.assertEqual(actual, [])

    def test_qa_preparation_and_stage_failures_do_not_go_green(self):
        for ready, stale in (('missing', False), ('missing', True), ('symlink', False)):
            with self.subTest(ready=ready, stale=stale):
                result, actual = self.run_qa(oa='true', phase3='true', ready=ready, stale=stale)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(actual, self.healthy + ['api'])
        for i, name in enumerate(self.before):
            with self.subTest(fail_at=name):
                result, actual = self.run_qa(oa='true', phase3='true', fail_at=name)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(actual, self.healthy + ['api'] + self.before[:i+1])
        stages = self.healthy + ['api'] + self.before + ['browser:true', 'phase3:true']
        for i, name in enumerate(['api', 'browser', 'phase3'] + self.after):
            with self.subTest(fail_at=name):
                result, actual = self.run_qa(oa='true', phase3='true', fail_at=name)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(actual, stages + self.after[:max(0, i-2)])
                if name == 'phase3':
                    self.assertEqual(result.stderr, '', result.stdout + result.stderr)
                    self.assertIn('Phase3 验收失败（exit=37）', result.stdout)
                    self.assertIn('api exit=0, browser exit=0, phase3 exit=37', result.stdout)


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
  success) [[ "$*" != *CONCAT_WS* ]] || echo 5:4:2; exit 0;;
esac
''')
        fake.chmod(0o700)
        for name in ("sleep", "python3"):
            path = bin_dir / name
            path.write_text("#!/bin/sh\nexit 0\n" if name == "sleep" else "#!/bin/sh\nmkdir -p docker/mysql/init\nfor unit in 10 11a 15 18; do printf 'UP ONLY\\n' > docker/mysql/init/zz-qa-$unit.sql; done\n")
            path.chmod(0o700)
        p = self.root / "docker" / "fetch-platform-schema.sh"
        p.parent.mkdir()
        p.write_text("exit 0\n")
        cmd = ["bash", str(HERE / "stack.sh")]
        env = os.environ | dict(PATH=str(bin_dir) + os.pathsep + os.environ["PATH"], MODE="success", FIXTURE_CALLS=str(calls),
                                GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted", GITHUB_RUN_ID="88", GITHUB_RUN_ATTEMPT="1",
                                RUNNER_TEMP=str(self.root), GITHUB_ENV=str(self.root / "github-env"), PROJECT="foray-verify-88-1",
                                ENV_FILE=str(self.root / ".env.verify"))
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


class StackContracts(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.calls = self.root / "calls.jsonl"
        self.env = os.environ | dict(PATH=str(self.bin) + os.pathsep + os.environ["PATH"],
            GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted", GITHUB_RUN_ID="88", GITHUB_RUN_ATTEMPT="1",
            RUNNER_TEMP=str(self.root), GITHUB_WORKSPACE=str(self.root), GITHUB_ENV=str(self.root / "github-env"), PROJECT="foray-qa-88-1",
            ENV_FILE=str(self.root / ".env.qa"), FIXTURE_CALLS=str(self.calls))
        docker = self.bin / "docker"
        docker.write_text("#!" + sys.executable + "\n" + r'''import json, os, sys
from pathlib import Path
a=sys.argv[1:]; mode=os.environ.get('MODE','ok')
# Only fake Docker logs local synthetic calls; production never sees fixture switches.
fixed = a[:2] == ['--host','unix:///var/run/docker.sock']
if fixed:
    assert a[2]=='--config' and a[3].endswith('/foray-qa-88-1.docker')
    a=a[4:]
with Path('calls.jsonl').open('a') as f: f.write(json.dumps(a)+'\n')
if fixed:
    mode=Path('fixture-mode').read_text() if Path('fixture-mode').exists() else 'ok'
    q=Path('fake-stack.json'); state=json.loads(q.read_text()) if q.exists() else {}
    project='foray-qa-88-1'; services=dict(zip(('mysql','redis','server','ui'),[c*64 for c in 'abcd']))
    save=lambda: q.write_text(json.dumps(state))
    if a[0]=='ps':
        if state: print('\n'.join(services.values()))
        elif mode=='old_container': print('1'*64)
    elif a[:2]==['volume','ls']:
        if state: print(project+'_mysql-data\n'+project+'_redis-data')
        elif mode=='old_volume' and 'name=' in a[-1]: print(project+'_mysql-data')
    elif a[:2]==['network','ls']:
        if state: print('e'*64)
    elif a[:2]==['volume','inspect']:
        name=a[-1].removeprefix(project+'_')
        print('local|'+project+'|'+name+'|2026-01-01T00:00:00Z|0')
    elif a[:2]==['network','inspect']:
        print(project+'_default|'+project+'|default')
    elif a[0]=='inspect':
        name=next((key for key, val in services.items() if val==a[-1]), a[-1].removeprefix(project+'-'))
        running='running' if state['app'] or (state['mysql'] and name=='mysql') else 'created'
        fmt=a[a.index('--format')+1]
        if 'working_dir' in fmt:
            cid=services[name]; mount='volume:'+project+'_mysql-data' if name=='mysql' else ''
            where=Path.cwd(); owner=project if mode!='wrong_owner' else 'SYNTHETIC_SECRET'
            print(f'{cid}|/{project}-{name}|{owner}|{name}|{where}|{where}/docker-compose.yml|{running}|{mount}')
        elif 'NetworkSettings.Ports' in fmt:
            ports={'mysql':('3306/tcp','3307'),'server':('48080/tcp','48080'),'ui':('80/tcp','18080')}
            mapping={}
            if name in ports:
                internal, host=ports[name]
                if mode=='wrong_port' and name=='mysql': host='3308'
                if mode=='wrong_api_port' and name=='server': host='48081'
                bind='0.0.0.0' if mode=='nonlocal_port' and name=='ui' else '127.0.0.1'
                mapping={internal:[{'HostIp':bind,'HostPort':host}]}
            print(running+'|'+json.dumps(mapping))
        elif '.Health' in fmt:
            print(running+'|'+('healthy' if mode!='unhealthy' else 'unhealthy'))
        else: print(running)
    elif a[0]=='compose':
        if 'create' in a:
            assert state=={}
            assert Path('.env.qa').stat().st_mode & 0o777 == 0o600
            state.update(mysql=False,app=False,pinned=False,configs=[4,22,29]); save()
        elif 'up' in a:
            assert '--no-recreate' in a
            if mode=='health_failure': sys.exit(9)
            if a[-1]=='mysql': state['mysql']=True
            else:
                assert state['mysql'] and state['pinned']
                state['app']=True
            save()
        elif 'down' in a:
            q.unlink()
        else: raise AssertionError(a)
    elif a[0]=='exec':
        assert a[2]==services['mysql'] and state['mysql']
        sql=sys.stdin.read()
        with Path('sql-steps').open('a') as f: f.write(sql.splitlines()[0]+'\n')
        if 'SELECT DATABASE()' in sql and 'START TRANSACTION' not in sql:
            assert '--protocol=TCP' in a
            print('foray_oa\t1' if mode!='wrong_db' else 'wrong_db\t1')
        elif 'START TRANSACTION' in sql:
            assert '--protocol=socket' in a and not state['app']
            assert 'DELETE FROM infra_file_config WHERE @qa_valid=1 AND id<>4' in sql and 'COMMIT;' in sql
            if mode=='pin_error': print('SYNTHETIC_SECRET',file=sys.stderr); sys.exit(7)
            state['pinned']=mode not in ('seed_bad','seed_multiple','seed_missing')
            if state['pinned']: state['configs']=[4] if mode!='residual_client' else [4,29]
            save(); print(int(state['pinned'] and state['configs']==[4]))
        elif 'CONCAT_WS' in sql:
            assert 'foray_notify_event' in sql and 'system_notify_message' in sql
            if mode=='query_failure': print('SYNTHETIC_SECRET',file=sys.stderr); sys.exit(7)
            print({'missing_tables':'4:4:2','missing_columns':'5:3:2','missing_index':'5:4:1','malformed_result':'SYNTHETIC_SECRET'}.get(mode,'5:4:2'))
        elif sql.startswith('WITH voucher AS'):
            assert 'v.id=108 AND p.id=210 AND v.application_id=304' in sql
            assert 'c.config_id=m.config_id AND BINARY c.path=BINARY m.path' in sql
            assert 'COUNT(*)=1' in sql and 'm.config_id=4' in sql and "LEFT(c.content,5)=X'255044462D'" in sql
            print('1' if mode=='ok' else '0')
        else:
            assert 'infra_file_config' in sql and 'SUM(CASE WHEN master=' in sql
            assert 'COUNT(*)=1' in sql
            print(int(state['pinned'] and state['configs']==[4] and mode not in ('active_drift','reintroduced_client')))
    else: raise AssertionError(a)
    sys.exit()

if a==['image','inspect','foray-oa-server:local','foray-oa-ui:local']:
    revision=os.environ['GITHUB_SHA']
    images=[{'Id':'sha256:'+digit*64,'RepoTags':[tag],
             'Config':{'Labels':{'org.opencontainers.image.revision':revision}}}
            for tag,digit in zip(a[2:],('a','b'))]
    # Corrupt the second item so tests also rule out partial stdout.
    if mode=='bad_revision': images[1]['Config']['Labels']['org.opencontainers.image.revision']='SYNTHETIC_SECRET'
    if mode=='missing_tag': images[1]['RepoTags']=['other:local']
    if mode=='string_tag': images[1]['RepoTags']=a[-1]
    if mode=='bad_id': images[1]['Id']='SYNTHETIC_SECRET'
    if mode=='duplicate_id': images[1]['Id']=images[0]['Id']
    if mode=='missing_field': del images[1]['Config']
    if mode=='too_few': images.pop()
    if mode=='too_many': images.append(images[0])
    if mode=='malformed': print('SYNTHETIC_SECRET'); sys.exit()
    if mode=='inspect_failure': print('SYNTHETIC_SECRET',file=sys.stderr); sys.exit(8)
    print(json.dumps(images))
elif a[:2]==['image','inspect']:
    fmt=a[a.index('--format')+1]
    assert '(index .Config "Cmd")' in fmt and '.Config.Cmd' not in fmt
    server=a[-1]=='foray-oa:verify'
    entry=['sh','-c','exec java $JAVA_OPTS -jar /app/foray-server.jar --spring.profiles.active=${SPRING_PROFILES_ACTIVE:-nas}'] if server else ['/docker-entrypoint.sh']
    cmd=None if server else ['nginx','-g','daemon off;']
    if mode=='empty_cmd': cmd=[] if server else cmd
    if mode=='bad_entry': entry=['unexpected']
    if mode=='bad_cmd': cmd=['unexpected']
    if mode=='bad_id': ident='invalid'
    else: ident='sha256:'+'a'*64
    if mode=='inspect_failure': print('SYNTHETIC_SECRET',file=sys.stderr); sys.exit(8)
    if mode=='malformed': print('SYNTHETIC_SECRET'); sys.exit()
    print(' '.join(map(json.dumps,[ident,entry,cmd])))
elif a[0]=='inspect':
    fmt=a[a.index('--format')+1]
    assert '.Config.Env' not in fmt and '.Log' not in fmt and '.Output' not in fmt
    if mode=='diagnostic_invalid': print('"SYNTHETIC_SECRET"'); sys.exit()
    print(' '.join(map(json.dumps,['a'*64,os.environ['PROJECT'],'mysql','exited',1,'unhealthy'])))
elif a[0]=='compose':
    if 'up' in a:
        if mode=='health_failure': sys.exit(9)
        for unit in ('10','11a','15','18'):
            p=Path('docker/mysql/init/zz-qa-'+unit+'.sql')
            assert p.stat().st_mode & 0o777 == 0o644
        assert Path(os.environ['ENV_FILE']).stat().st_mode & 0o777 == 0o600
    if 'exec' in a:
        assert 'CONCAT_WS' in a[-1] and 'foray_notify_event' in a[-1] and 'system_notify_message' in a[-1]
        assert 'DROP ' not in a[-1] and 'ALTER ' not in a[-1]
        if mode=='query_failure': print('SYNTHETIC_SECRET',file=sys.stderr); sys.exit(7)
        print({'missing_tables':'4:4:2','missing_columns':'5:3:2','missing_index':'5:4:1','malformed_result':'SYNTHETIC_SECRET'}.get(mode,'5:4:2'))
    if 'ps' in a: print('a'*64)
else: raise AssertionError(a)
''')
        docker.chmod(0o700)
        # Run the unchanged mainline staging implementation and actual UP sources.
        for relative in ['docker-compose.yml', 'docker/verify/qa/attachment_db.py', 'docker/verify/qa/api/oa_migrations.py', 'sql/mysql/oa-10-up.sql',
                         'sql/mysql/oa-15-up.sql', 'sql/mysql/oa-18-up.sql',
                         'yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-up.sql']:
            out=self.root/relative
            out.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(ROOT/relative,out)
        (self.root/'docker/mysql/init').mkdir(parents=True)
        fetch=self.root/'docker/fetch-platform-schema.sh'
        fetch.write_text('exit 0\n')

    def run_stack(self, command, mode='ok', project='qa', overrides=None):
        project=f'foray-{project}-88-1'
        env=self.env | dict(MODE=mode, PROJECT=project, ENV_FILE=str(self.root/('.env.qa' if '-qa-' in project else '.env.verify')))
        (self.root/'fixture-mode').write_text(mode)
        return subprocess.run(['bash','-c','umask 077; exec bash "$1" "$2"','fixture',str(HERE/'stack.sh'),command],
                              cwd=self.root, env=env | (overrides or {}), capture_output=True, text=True)

    def test_mainline_stage_umask_difference_and_existing_file_rejected(self):
        command = [sys.executable, '-B', 'docker/verify/qa/api/oa_migrations.py', 'stage']
        # The mainline stage inherits its caller umask: 077 yields unreadable
        # SQL for the image's non-root mysql user, unlike the old 022 step.
        for mask, expected in [('077', 0o600), ('022', 0o644)]:
            result = subprocess.run(['bash', '-c', 'umask "$1"; shift; exec "$@"', 'fixture', mask, *command],
                                    cwd=self.root, env=self.env, capture_output=True)
            self.assertEqual(result.returncode, 0)
            for unit in ('10', '11a', '15', '18'):
                staged=self.root/f'docker/mysql/init/zz-qa-{unit}.sql'
                self.assertEqual(stat.S_IMODE(staged.stat().st_mode), expected)
                staged.unlink()
        # Existing stage material must fail, not overwrite or start a stack.
        staged=self.root/'docker/mysql/init/zz-qa-10.sql'
        staged.write_text('protected fixture')
        result=self.run_stack('start',project='verify')
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(staged.read_text(), 'protected fixture')
        self.assertFalse(self.calls.exists())
        self.assertFalse((self.root/'.env.qa').exists())

    def test_optional_image_cmd_and_required_runtime(self):
        workflow=(ROOT/'.github/workflows/release-verify.yml').read_text()
        self.assertIn('stack.sh source-images',workflow)
        self.assertNotIn('{{json .Config.Cmd}}',workflow)
        for optimized in ('', '1'):
            with patch.dict(self.env, PYTHONOPTIMIZE=optimized):
                for mode in ('ok','empty_cmd','bad_entry','bad_cmd','bad_id','inspect_failure','malformed'):
                    with self.subTest(optimized=optimized, mode=mode):
                        result=self.run_stack('source-images',mode)
                        self.assertEqual(result.returncode==0,mode in ('ok','empty_cmd'),mode)
                        self.assertNotIn('SYNTHETIC_SECRET',result.stdout+result.stderr)

    def test_image_ids_reject_invalid_metadata_in_both_python_modes(self):
        expected = {tag: {'id': 'sha256:'+digit*64, 'revision': SHA}
                    for tag, digit in [('foray-oa-server:local', 'a'), ('foray-oa-ui:local', 'b')]}
        for optimized in ('', '1'):
            with patch.dict(self.env, PYTHONOPTIMIZE=optimized, GITHUB_SHA=SHA):
                result = self.run_stack('image-ids')
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(json.loads(result.stdout), expected)
                for mode in ('bad_revision', 'missing_tag', 'string_tag', 'bad_id', 'duplicate_id',
                             'missing_field', 'too_few', 'too_many', 'malformed', 'inspect_failure'):
                    with self.subTest(optimized=optimized, mode=mode):
                        result = self.run_stack('image-ids', mode)
                        self.assertNotEqual(result.returncode, 0)
                        self.assertEqual(result.stdout, '')
                        self.assertNotIn('SYNTHETIC_SECRET', result.stderr)
                with patch.dict(self.env, GITHUB_SHA='invalid'):
                    result = self.run_stack('image-ids')
                    self.assertNotEqual(result.returncode, 0)
                    self.assertEqual(result.stdout, '')

    def test_private_umask_public_up_and_fail_closed_schema(self):
        for project in ('qa','verify'):
            for mode in ('ok','health_failure','query_failure','missing_tables','missing_columns','missing_index','malformed_result'):
                with self.subTest(project=project,mode=mode):
                    result=self.run_stack('start',mode,project)
                    self.assertEqual(result.returncode==0,mode=='ok',result.stderr)
                    self.assertNotIn('SYNTHETIC_SECRET',result.stdout+result.stderr)
                    for unit in ('10','11a','15','18'):
                        staged=self.root/f'docker/mysql/init/zz-qa-{unit}.sql'
                        self.assertEqual(stat.S_IMODE(staged.stat().st_mode),0o644)
                        # Exactly the same UP-only stage body; no DOWN source is copied.
                        import importlib.util
                        spec=importlib.util.spec_from_file_location('fixture_migrations',self.root/'docker/verify/qa/api/oa_migrations.py')
                        module=importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
                        self.assertEqual(staged.read_text(),'USE foray_oa;\n'+module.migration(unit,'up'))
                        staged.unlink()  # only this test's TemporaryDirectory fixture
                    env_file=self.root/('.env.qa' if project=='qa' else '.env.verify')
                    self.assertEqual(stat.S_IMODE(env_file.stat().st_mode),0o600)
                    if project=='qa' and (self.root/'foray-qa-88-1.json').exists():
                        self.assertEqual(self.run_stack('stop').returncode, 0)
                    else:
                        env_file.unlink()
        calls=[json.loads(x) for x in self.calls.read_text().splitlines()]
        self.assertTrue(any('up' in x for x in calls))
        self.assertFalse(any('logs' in x for x in calls))

    def test_qa_uses_mysql_only_before_application_start(self):
        result = self.run_stack('start')
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = [json.loads(line) for line in self.calls.read_text().splitlines()]
        starts = [args for args in calls if 'up' in args]
        self.assertEqual(len(starts), 2)
        self.assertEqual(starts[0][-1], 'mysql')
        self.assertEqual([s for s in (self.root/'sql-steps').read_text().splitlines()
                          if s.startswith(('SELECT DATABASE()', 'START TRANSACTION;'))],
                         ['SELECT DATABASE(), 1;', 'START TRANSACTION;', 'SELECT DATABASE(), 1;',
                          'SELECT DATABASE(), 1;', 'SELECT DATABASE(), 1;'])

    def test_qa_context_and_preexisting_objects_block_before_creation(self):
        for mode, env in [('old_volume', {}), ('old_container', {}), ('ok', {'GITHUB_ACTIONS':'false'}),
                          ('ok', {'GITHUB_WORKSPACE':'/wrong'}), ('ok', {'GITHUB_RUN_ATTEMPT':'2'}),
                          ('ok', {'ENV_FILE':str(self.root/'.env.verify')}),
                          ('ok', {'FORAY_SERVER_BIND':'0.0.0.0'}), ('ok', {'FORAY_API_URL':'http://127.0.0.1:48080/path'}),
                          ('ok', {'COMPOSE_PROJECT_NAME':'wrong'}), ('ok', {'COMPOSE_FILE':'/wrong'}),
                          ('ok', {'DOCKER_HOST':'tcp://bad.invalid'})]:
            with self.subTest(mode=mode, env=env):
                result=self.run_stack('start', mode, overrides=env)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(self.run_stack('stop', mode).returncode, 0)
                self.assertFalse((self.root/'.env.qa').exists())
                self.assertFalse((self.root/'fake-stack.json').exists())
        self.assertNotIn('"down"', self.calls.read_text())
        protected=self.root/'protected'
        protected.write_text('fixture')
        (self.root/'.env.qa').symlink_to(protected)
        self.assertNotEqual(self.run_stack('start').returncode,0)
        self.assertNotEqual(self.run_stack('stop').returncode,0)
        self.assertEqual(protected.read_text(),'fixture')

    def test_qa_rejects_invalid_seed_and_never_starts_app_on_failure(self):
        for mode in ('wrong_db','unhealthy','seed_bad','seed_multiple','seed_missing','pin_error','active_drift','residual_client'):
            with self.subTest(mode=mode):
                result=self.run_stack('start',mode)
                self.assertNotEqual(result.returncode,0)
                self.assertNotIn('SYNTHETIC_SECRET',result.stdout+result.stderr)
                self.assertFalse(json.loads((self.root/'fake-stack.json').read_text())['app'])
                self.assertEqual(self.run_stack('stop').returncode,0)
                for staged in (self.root/'docker/mysql/init').glob('zz-qa-*.sql'):
                    staged.unlink()

    def run_qa_entry(self, rel, *, fake_browser=False, **overrides):
        for source in ('run.sh', 'api/run.sh', 'browser/run.sh', 'phase3/run.sh', 'phase3/browser/run.sh', 'attachment_env.sh'):
            path = self.root / 'docker/verify/qa' / source
            path.parent.mkdir(exist_ok=True, parents=True)
            shutil.copyfile(ROOT / 'docker/verify/qa' / source, path)
        shutil.copyfile(ROOT / 'docker/verify/guard.sh', self.root / 'docker/verify/guard.sh')
        # Marker stubs guarantee no real HTTP, mysql or browser can be tried.
        for name in ('mysql', 'curl', 'node'):
            shim = self.bin / name
            if name == 'node' and fake_browser:
                shim.write_text('#!/bin/sh\n'
                                'if [ "$1" = -p ]; then echo 20; exit 0; fi\n'
                                '[ "$1" = "$GITHUB_WORKSPACE/docker/verify/qa/browser/browser.mjs" ] || exit 2\n'
                                'echo browser >> "$GITHUB_WORKSPACE/downstream"\n')
            else:
                shim.write_text('#!/bin/sh\nprintf "%s\\n" "${0##*/}" >> "$GITHUB_WORKSPACE/downstream"\nexit 2\n')
            shim.chmod(0o700)
        return subprocess.run(['/bin/bash', f'docker/verify/qa/{rel}'], cwd=self.root, env=self.env | overrides,
                              capture_output=True, text=True, timeout=20)

    def test_qa_entrypoints_block_unsafe_targets_without_any_io(self):
        for rel in ('run.sh', 'api/run.sh', 'browser/run.sh', 'phase3/run.sh', 'phase3/browser/run.sh'):
            for overrides in ({'GITHUB_ACTIONS': 'false'}, {'QA_DB_PORT': '3308'},
                              {'QA_API_BASE': 'http://127.0.0.1:48081/admin-api'},
                              {'FORAY_UI_URL': 'http://127.0.0.1:18081'},
                              {'DOCKER_CONTEXT': 'some-context'}, {'DOCKER_HOST': 'tcp://example.invalid:2375'},
                              {'DOCKER_CONFIG': '/wrong'}, {'COMPOSE_FILE': '/wrong'},
                              {'QA_REDIS_HOST': '127.0.0.1'}, {'HTTP_PROXY': 'http://127.0.0.1:8800'}):
                with self.subTest(rel=rel, overrides=overrides):
                    result = self.run_qa_entry(rel, **overrides)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn('identity=failed', result.stderr)
                    self.assertFalse(self.calls.exists())
                    self.assertFalse((self.root/'downstream').exists())

    def test_ordinary_browser_and_scheduler_direct_calls_are_closed(self):
        cases = [
            ([sys.executable, '-B', str(ROOT/'docker/verify/qa/api/test_scheduler.py')],
             'client targets unavailable'),
        ]
        node = shutil.which('node')
        if node:
            probe = self.root/'no-fetch.cjs'
            probe.write_text("globalThis.fetch = () => { require('node:fs').writeFileSync('downstream', 'fetch'); throw Error('unexpected fetch') };\n")
            cases.append(([node, '--require', str(probe), str(ROOT/'docker/verify/qa/browser/browser.mjs')],
                          'owned hosted QA stack required'))
        for argv, error in cases:
            with self.subTest(entry=argv[-1]):
                result = subprocess.run(argv, cwd=self.root, capture_output=True, text=True, timeout=10,
                                        env=self.env | {'GITHUB_ACTIONS': 'false',
                                                        'FORAY_API_URL': 'http://127.0.0.1:48081',
                                                        'QA_EVIDENCE_DIR': str(self.root/'evidence')})
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(error, result.stderr)
                self.assertFalse(self.calls.exists())
                self.assertFalse((self.root/'downstream').exists())
                self.assertFalse((self.root/'evidence'/'shots').exists())

    def test_ordinary_browser_shell_reaches_node_with_owned_stack(self):
        self.assertEqual(self.run_stack('start').returncode, 0)
        try:
            result = self.run_qa_entry('browser/run.sh', fake_browser=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual((self.root/'downstream').read_text().splitlines(), ['browser'])
        finally:
            self.assertEqual(self.run_stack('stop').returncode, 0)

    def test_qa_entry_reads_owned_actual_publications_and_only_db_client(self):
        self.assertEqual(self.run_stack('start').returncode, 0)
        self.assertEqual(json.loads((self.root/'fake-stack.json').read_text())['configs'], [4])
        command = [sys.executable, '-B', 'docker/verify/qa/attachment_db.py']
        for mode in ('wrong_port','wrong_api_port','nonlocal_port','wrong_owner','reintroduced_client'):
            with self.subTest(mode=mode):
                (self.root/'fixture-mode').write_text(mode)
                n = len((self.root/'sql-steps').read_text().splitlines())
                result = self.run_qa_entry('phase3/run.sh')
                self.assertIn('entry-env=failed', result.stderr)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(len((self.root/'sql-steps').read_text().splitlines()) - n,
                                 2 if mode == 'reintroduced_client' else 0)
                self.assertFalse((self.root/'downstream').exists())
        (self.root/'fixture-mode').write_text('ok')
        result = subprocess.run([*command, 'entry-env'], cwd=self.root, env=self.env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        for line in ('export QA_DB_PORT=3307', 'export QA_API_BASE=http://127.0.0.1:48080/admin-api',
                     'export FORAY_UI_URL=http://127.0.0.1:18080', 'export DOCKER_HOST=unix:///var/run/docker.sock'):
            self.assertIn(line, result.stdout.splitlines())
        self.assertEqual(self.run_stack('stop').returncode, 0)

    def test_qa_mysql_clients_use_owned_tcp_route_and_no_password_argv(self):
        self.assertEqual(self.run_stack('start').returncode, 0)
        helper = [sys.executable, '-B', 'docker/verify/qa/attachment_db.py', 'entry-env']
        env_result = subprocess.run(helper, cwd=self.root, env=self.env, capture_output=True, text=True)
        self.assertEqual(env_result.returncode, 0, env_result.stderr)
        import shlex
        values = dict(shlex.split(line)[1].split('=', 1) for line in env_result.stdout.splitlines())
        for name in ('api/lib.py', 'phase3/qa_api.py'):
            path = ROOT / 'docker/verify/qa' / name
            with self.subTest(client=name):
                result = subprocess.run([sys.executable, '-B', '-c', r'''import importlib.util, os, subprocess, sys
from unittest.mock import patch
# Load the candidate Python client and a synthetic proof. No daemon/socket available.
from types import SimpleNamespace
sys.modules['attachment_db'] = SimpleNamespace(require_qa_targets=lambda: None,
                                             QARedirectRejected=ValueError, qa_urlopen=None)
spec = importlib.util.spec_from_file_location('client', sys.argv[1]); mod = importlib.util.module_from_spec(spec); spec.loader.exec_module(mod)
for direct in (True, False):
    mod._MYSQL = None
    with patch.object(mod.shutil, 'which', return_value='/fake/mysql' if direct else None), patch.object(mod.subprocess, 'run') as run:
        run.return_value = subprocess.CompletedProcess([], 0, '1\n', '')
        assert mod.sql('SELECT 1') == '1'
        args = run.call_args.args[0]; env = run.call_args.kwargs['env']
        mysql = args if direct else args[args.index('mysql')+1:]
        assert mysql == ['mysql', '--no-defaults', '--protocol=TCP', '-h', '127.0.0.1', '-P',
                         '3307' if direct else '3306', '-u', 'root', '--default-character-set=utf8mb4', '-N', '-B', '-D', 'foray_oa']
        assert env['MYSQL_PWD'] == os.environ['MYSQL_ROOT_PASSWORD'] and env['MYSQL_TEST_LOGIN_FILE'] == '/dev/null'
        if not direct:
            assert args[:-len(mysql)] == ['docker', 'compose', '-p', os.environ['PROJECT'], '--env-file', os.environ['ENV_FILE'],
                                         'exec', '-T', '-e', 'MYSQL_PWD', '-e', 'MYSQL_TEST_LOGIN_FILE', 'mysql']
            assert env['DOCKER_HOST'] == 'unix:///var/run/docker.sock' and env['COMPOSE_FILE'].endswith('/docker-compose.yml')
''', str(path)], cwd=self.root, env=self.env | values | {'QA_EVIDENCE_DIR': str(self.root/'evidence')},
                                        capture_output=True, text=True, timeout=10)
                self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.run_stack('stop').returncode, 0)

    def test_http_clients_refuse_redirect_and_discard_sensitive_metadata(self):
        source = ROOT / 'docker/verify/qa'
        result = subprocess.run([sys.executable, '-B', '-c', r'''import io, os, sys, urllib.request
from email.message import Message
from urllib.response import addinfourl
from unittest.mock import patch
qa = sys.argv[1]
sys.path[:0] = [qa, qa + '/api', qa + '/phase3']
import attachment_db, lib, multipart_qa, qa_api
marker = 'SYNTHETIC_SECRET'
for status in (301, 302, 303, 304, 307, 308):
    for call in (lambda: lib.call('GET', '/test', token=marker),
                 lambda: lib.call('GET', '/test', token=marker, raw=True),
                 lambda: qa_api.call('GET', '/test', token=marker, raw=True),
                 lambda: qa_api.call('POST', '/test', token=marker, files={'file': ('a.pdf', b'x', 'application/pdf')}),
                 lambda: multipart_qa.mp('/test', marker, {}, 'a.pdf', b'x', 'application/pdf')):
        def reply(req):
            assert req.full_url == 'http://127.0.0.1:48080/admin-api/test'
            assert req.get_header('Authorization') == 'Bearer ' + marker
            headers = Message(); headers['Location'] = 'http://127.0.0.1:48081/' + marker
            response = addinfourl(io.BytesIO(marker.encode()), headers, req.full_url, status)
            response.msg = marker
            return response
        with patch.object(attachment_db, 'require_qa_targets'), patch.object(lib, 'require_qa_targets'), \
             patch.object(qa_api, 'require_qa_targets'), patch.object(urllib.request.HTTPHandler, 'http_open', side_effect=reply) as send:
            out = call()
            assert out['http'] == 0 and out['code'] == -1 and marker not in str(out), out
            send.assert_called_once()
''', str(source)], cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_redis_direct_call_denied_before_business_subprocess(self):
        source = ROOT / 'docker/verify/qa/phase3'
        for override in ({'GITHUB_ACTIONS': 'false'}, {'QA_REDIS_HOST': '127.0.0.1', 'QA_REDIS_PORT': '6380'}):
            result = subprocess.run([sys.executable, '-B', '-c',
                                     'import sys; sys.path.insert(0, sys.argv[1]); import qa_api; qa_api.redis_run("PING")',
                                     str(source)], cwd=self.root, env=self.env | override, capture_output=True,
                                    text=True, timeout=10)
            self.assertIn('client targets unavailable', result.stderr)
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(self.calls.exists())

    def test_scheduler_reuses_validated_context_for_sql_while_java_is_paused(self):
        source = ROOT / 'docker/verify/qa'
        result = subprocess.run([sys.executable, '-B', '-c', r'''import os, subprocess, sys
from unittest.mock import patch
qa = sys.argv[1]
sys.path[:0] = [qa, qa + '/api']
import attachment_db, lib, test_scheduler
keys = ('MYSQL_ROOT_PASSWORD', 'FORAY_REDIS_PASSWORD', 'DOCKER_HOST', 'DOCKER_CONFIG',
        'COMPOSE_PROJECT_NAME', 'COMPOSE_FILE', 'MYSQL_TEST_LOGIN_FILE')
targets = {key: 'synthetic' for key in keys}
with patch.dict(os.environ, targets), patch.object(attachment_db, 'verified_targets', return_value=(targets, None)) as verify, \
     patch.object(attachment_db, 'Stack'), patch.object(lib, '_mysql', return_value=['mysql']), \
     patch.object(lib.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, '1\n', '')) as sql:
    test_scheduler.require_qa_targets()
    # Java is now paused: a fresh health/ownership check would refuse it.
    verify.side_effect = AssertionError('unexpected second attestation')
    assert lib.sql('SELECT 1') == '1'
    verify.assert_called_once()
    sql.assert_called_once()
''', str(source)], cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_qa_requires_same_owned_stack_and_strict_read_only_proof(self):
        self.assertEqual(self.run_stack('start').returncode,0)
        def proof(mode, args):
            (self.root/'fixture-mode').write_text(mode)
            return subprocess.run([sys.executable, '-B', 'docker/verify/qa/attachment_db.py', 'proof'],
                                  cwd=self.root, env=self.env | {'MODE':mode}, input=args,
                                  capture_output=True, text=True)
        for mode, args, passed in [('ok','108 304 210',True), ('wrong_row','108 304 210',False),
                                   ('missing_row','108 304 210',False), ('wrong_pdf','108 304 210',False),
                                   ('wrong_owner','108 304 210',False), ('active_drift','108 304 210',False),
                                   ('ok','1; SYNTHETIC_SECRET 304 210',False), ('ok','9223372036854775808 304 210',False)]:
            with self.subTest(mode=mode):
                result=proof(mode,args)
                self.assertEqual(result.returncode==0,passed,result.stderr)
                self.assertNotIn('SYNTHETIC_SECRET',result.stdout+result.stderr)
        self.assertNotEqual(self.run_stack('stop','wrong_owner').returncode,0)
        self.assertTrue((self.root/'fake-stack.json').exists())
        self.assertEqual(self.run_stack('stop').returncode,0)
        self.assertFalse((self.root/'fake-stack.json').exists())

    def test_diagnostic_allowlist_does_not_leak_unknown_values(self):
        for mode in ('ok','diagnostic_invalid'):
            result=self.run_stack('mysql-diagnostic',mode)
            self.assertEqual(result.returncode,0)
            self.assertNotIn('SYNTHETIC_SECRET',result.stdout+result.stderr)
            self.assertIn('mysql diagnostic:',result.stdout)
        script=(HERE/'stack.sh').read_text()
        self.assertNotIn('docker logs',script)


if __name__ == "__main__":
    unittest.main(verbosity=2)
