#!/usr/bin/env python3
"""Validate ordinary/full JUnit, Node TAP and same-run build artifact manifests."""
import argparse
import ast
from collections import Counter, defaultdict
import glob
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "qa" / "phase3"))
from junit_gate import METHOD_RE, REQUIRED_CLASSES, normalize_case_name, strip_java_noise  # noqa: E402
from plan import git, object_id  # noqa: E402

OWN = "cn.iocoder.yudao.module.foray."
# The real MySQL class is independently checked by the existing stricter gate.
# These are the upstream real-client fixture skips already present in the frozen full run.
UPSTREAM_SKIPS = {
    "SmsClientTests": 7, "MailSendServiceImplTest": 1, "S3FileClientTest": 6,
    "LocalFileClientTest": 2, "FtpFileClientTest": 1, "SftpFileClientTest": 1,
    "RemoteFileClientStreamIntegrationTest": 3,
}
BUILD_PARAMS = {
    "jar": "temurin-17/maven-3.9.11; mvn -B -ntp -pl foray-server -am -DskipTests package",
    "dist": "node-20; npm ci && npm run typecheck && npm run lint && npm run build:only",
    "images": "Dockerfile ci-artifact; server and UI revision=checkout_sha; images saved for same-run QA/release",
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def decode_json(path):
    return json.loads(path.read_text(encoding="utf-8"))


def java_suites(source, full):
    suites = {}
    for path in sorted(source.glob("yudao-module-foray-*/**/src/test/java/cn/iocoder/yudao/module/foray/**/*Test.java")):
        raw = path.read_text(encoding="utf-8")
        package = re.search(r"(?m)^package\s+([\w.]+);", raw)
        require(package and package[1].startswith(OWN), f"unknown Java package: {path}")
        name = f"{package[1]}.{path.stem}"
        if not full and path.stem == REQUIRED_CLASSES[0]:
            continue
        text = strip_java_noise(raw)
        ann = r"@(?:Test|ParameterizedTest)\b"
        text = re.sub(r"(@Test)[ \t]+(?=\w)", r"\1\n", text)
        require(not re.search(r"@(?:RepeatedTest|TestFactory|TestTemplate)\b", text), f"unmapped Java test annotations: {name}")
        methods = [m[2] for m in METHOD_RE.finditer(text) if re.search(ann, m[1])]
        require(methods and len(methods) == len(re.findall(ann, text)) and len(set(methods)) == len(methods),
                f"unmapped or duplicate Java test methods: {name}")
        require(name not in suites, f"duplicate suite source: {name}")
        suites[name] = set(methods)
    require(suites and (not full or any(k.endswith("." + REQUIRED_CLASSES[0]) for k in suites)), "missing Foray source suites")
    return suites


def junit(reports, source, full):
    expected = java_suites(source, full)
    actual = defaultdict(set)
    seen, totals, upstream = set(), Counter(), Counter()
    paths = sorted(glob.glob(str(reports / "**/target/surefire-reports/TEST-*.xml"), recursive=True))
    require(paths, "missing fresh JUnit reports")
    for name in paths:
        root = ET.parse(name).getroot()
        suite = root.get("name", "")
        key = (str(Path(name).parent), suite)
        tests, skipped, failed, errors = (int(root.attrib[field]) for field in ("tests", "skipped", "failures", "errors"))
        cases = root.findall("testcase")
        require(root.tag == "testsuite" and suite and key not in seen and tests == len(cases) and tests >= 0,
                f"invalid/duplicate JUnit report: {name}")
        seen.add(key)
        require(not failed and not errors and skipped == sum(c.find("skipped") is not None for c in cases),
                f"failed or malformed JUnit report: {name}")
        require(not any(c.find(tag) is not None for c in cases for tag in ("failure", "error", "flakyFailure", "flakyError", "rerunFailure", "rerunError")),
                f"failed or retried JUnit case: {name}")
        own = suite.startswith(OWN)
        if tests == 0:
            base = suite.split("$", 1)[0]
            # JUnit emits a zero-count parent for @Nested-only classes. The
            # exact union of executable child methods is mandatory below.
            children = list(Path(name).parent.glob(f"TEST-{suite}$*.xml"))
            # Surefire may emit this empty placeholder when the fixture is intentionally absent.
            excluded_mysql = not full and own and suite == base and suite.rsplit(".", 1)[-1] == REQUIRED_CLASSES[0]
            require(skipped == 0 and (excluded_mysql or (own and base in expected and children)),
                    f"unexpected zero-test JUnit report: {name}")
            continue
        if skipped:
            short = suite.rsplit(".", 1)[-1]
            require(full and not own and short in UPSTREAM_SKIPS and suite.startswith(("cn.iocoder.yudao.module.system.", "cn.iocoder.yudao.module.infra.")),
                    f"unexpected JUnit skip: {suite}")
            upstream[short] += skipped
            require(upstream[short] <= UPSTREAM_SKIPS[short], f"extra skips: {suite}")
        names = [normalize_case_name(c.get("name")) for c in cases]
        require(all(names) and len(set(names)) == len(names) and all(c.get("classname") == suite for c in cases),
                f"invalid JUnit case identity: {name}")
        if own:
            base = suite.split("$", 1)[0]
            require(base in expected, f"unexpected own suite: {suite}")
            if not actual.get(base):
                totals["foray_source_classes"] += 1
            actual[base].update(re.split(r"[\[(]", method, maxsplit=1)[0] for method in names)
            totals["foray_cases"] += tests
        totals["all_passed"] += tests - skipped
        totals["legacy_upstream_skips"] += skipped
    require(dict(actual) == expected,
            "Foray JUnit missing/extra source methods: " + "; ".join(f"{name}: missing {sorted(methods - actual.get(name, set()))}, extra {sorted(actual.get(name, set()) - methods)}"
                                                        for name, methods in expected.items() if methods != actual.get(name)))
    if full:
        modules = {str(Path(path).relative_to(reports)).split("/", 1)[0] for path in paths}
        require({"yudao-module-system", "yudao-module-infra", "yudao-module-bpm", "foray-server"} <= modules,
                "full reactor is missing expected project/upstream module evidence")
    totals["reports"] = len(paths)
    return {**totals, "mode": "full" if full else "ordinary (FundMysqlConcurrencyTest not run)", "upstream_skips_by_class": dict(upstream)}


def node_tap(path, source):
    text = path.read_text(encoding="utf-8")
    expected = re.findall(r"(?m)^test\('([^'\n]+)'\s*,", source.read_text(encoding="utf-8"))
    names = re.findall(r"(?m)^ok (\d+) - ([^\n]+)$", text)
    require(expected and len(set(expected)) == len(expected), "missing or duplicate interaction source tests")
    require(names == [(str(i), name) for i, name in enumerate(expected, 1)], "missing/extra/skipped Node interaction tests")
    n = len(expected)
    for label, count in (("tests", n), ("pass", n), ("fail", 0), ("cancelled", 0), ("skipped", 0), ("todo", 0)):
        require(re.findall(rf"(?m)^# {label} (\d+)$", text) == [str(count)], f"bad Node TAP summary: {label}")
    require(re.findall(r"(?m)^1\.\.(\d+)$", text) == [str(n)] and not re.search(r"(?m)^not ok ", text), "bad Node TAP plan/outcome")
    return {"passed": n, "failed": 0, "skipped": 0}


def digest(path):
    hashed = hashlib.sha256()
    with path.open("rb") as content:
        for data in iter(lambda: content.read(1024 * 1024), b""):
            hashed.update(data)
    return hashed.hexdigest()


def inventory(kind, directory):
    layout = {
        "jar": ("foray-server.jar",),
        "dist": ("dist/index.html",),
        "images": ("current-images.tar.gz", "images.json"),
    }
    expected = layout[kind]
    for name in expected:
        require((directory / name).is_file(), f"missing artifact member: {name}")
    paths = sorted(directory.rglob("*"))
    require(not any(path.is_symlink() or not (path.is_dir() or path.is_file()) for path in paths), "invalid artifact entry")
    files = {p.relative_to(directory).as_posix(): p for p in paths if p.is_file() and p != directory / "manifest.json"}
    require(set(files) == set(expected) if kind != "dist" else all(k.startswith("dist/") for k in files) and len(files) > 1,
            "unexpected artifact layout")
    require(all(p.stat().st_size for p in files.values()), "empty artifact member")
    if kind == "jar":
        with zipfile.ZipFile(files["foray-server.jar"]) as jar:
            manifest = jar.read("META-INF/MANIFEST.MF")
            require(b"Main-Class: org.springframework.boot.loader." in manifest and b"Start-Class:" in manifest
                    and any(p.startswith("BOOT-INF/classes/") for p in jar.namelist()), "not an executable server JAR")
    return {p: {"size": f.stat().st_size, "sha256": digest(f)} for p, f in files.items()}


def identity():
    values = {name: os.environ["GITHUB_" + name.upper()] for name in ("repository", "run_id", "run_attempt", "sha", "ref", "event_name")}
    values["tree"] = git("rev-parse", "HEAD^{tree}").decode().strip()
    require(object_id(values["sha"]) and values["sha"] == git("rev-parse", "HEAD").decode().strip(), "artifact checkout mismatch")
    if values["event_name"] == "pull_request":
        pr = decode_json(Path(os.environ["GITHUB_EVENT_PATH"]))["pull_request"]
        values.update(pr_head=pr["head"]["sha"], pr_base=pr["base"]["sha"])
    return values


def artifact(operation, kind, directory, tools):
    path = directory / "manifest.json"
    bound = {"schema": "foray-ci-artifact/1", "kind": kind, "identity": identity(), "parameters": BUILD_PARAMS[kind],
             "files": inventory(kind, directory)}
    if operation == "seal":
        bound["toolchain"] = tools.read_text(encoding="utf-8").strip()
        require(bound["toolchain"], "missing toolchain evidence")
        with path.open("x", encoding="utf-8") as out:
            json.dump(bound, out, ensure_ascii=False, indent=2, sort_keys=True)
    else:
        actual = decode_json(path)
        toolchain = actual.pop("toolchain", None)
        require(actual == bound and isinstance(toolchain, str) and toolchain.strip(), "artifact manifest/digest/build identity mismatch")
    return {"kind": kind, "file_count": len(bound["files"]), "manifest_sha256": digest(path), **bound["identity"]}


def catalog(name):
    # Read the existing source-of-truth without importing its module, which
    # creates evidence directories at import time.
    root = Path(__file__).resolve().parents[1]
    program = ast.parse((root / "qa/phase3/acceptance_index.py").read_text(encoding="utf-8"))
    for stmt in program.body:
        if isinstance(stmt, ast.Assign) and any(isinstance(t, ast.Name) and t.id == name for t in stmt.targets):
            return ast.literal_eval(stmt.value)
    raise ValueError(f"missing Phase3 catalog: {name}")


def acceptance(path):
    data = decode_json(path)
    current = identity()
    need = {"sha": current["sha"], "run_id": current["run_id"], "attempt": current["run_attempt"]}
    require(all(data.get(k) == v for k, v in need.items()), "Phase3 index does not belong to this run/attempt/checkout")
    summary, items, sources = (data[k] for k in ("summary", "items", "sources"))
    require(data.get("schema") == "phase3-acceptance-index/2.0" and data.get("mode") == "hosted" and data.get("errors") == []
            and [item["id"] for item in items] == [row[0] for row in catalog("ITEMS")]
            and all(item["verdict"] == "pass" and item["checks"] and all(check["status"] == "passed" for check in item["checks"]) for item in items)
            and summary == {"passed": len(items), "failed": 0, "not_run": 0, "errors": 0}
            and sources == dict.fromkeys(("finance", "attendance", "browser", "auth"), True), "Phase3 index reports incomplete or failed coverage")
    browser, auth = data["browser"], data["auth"]
    require(browser["reportPresent"] is True and browser["total"] > 0 and browser["failed"] == 0
            and browser["sixViewports"] == catalog("SIX_VIEWPORTS") and browser["skipped"] == browser["informationalSkipped"]
            and auth["present"] is True and auth["failed"] == 0 and auth["total"] > 0
            and set(catalog("AUTH_REQUIRED")) <= set(auth["groups"]), "Phase3 browser/auth scope incomplete")
    return summary


SERVICES = {"mysql", "redis", "server", "ui"}
CONTAINER_ID = re.compile(r"[0-9a-f]{64}")
HEALTH_FORMAT = ('{"id":{{json .Id}},"project":{{json (index .Config.Labels "com.docker.compose.project")}},'
                 '"service":{{json (index .Config.Labels "com.docker.compose.service")}},'
                 '"status":{{json .State.Status}},"running":{{json .State.Running}},'
                 '"health":{{if .State.Health}}{{json .State.Health.Status}}{{else}}null{{end}}}')


def stack_project(current, role):
    run, attempt = current["run_id"], current["run_attempt"]
    require(all(re.fullmatch(r"[1-9][0-9]*", value) for value in (run, attempt)), "invalid stack run/attempt")
    return f"foray-{role}-{run}-{attempt}"


def reject_duplicate_keys(pairs):
    result = dict(pairs)
    require(len(result) == len(pairs), "duplicate stack evidence key")
    return result


def validate_stack(report, current, role):
    project = stack_project(current, role)
    require(isinstance(report, dict) and set(report) == {"schema", "identity", "project", "containers"}
            and report["schema"] == "foray-compose-health/1" and report["identity"] == current
            and report["project"] == project, "stack evidence does not match the current project and run")
    records = report["containers"]
    require(isinstance(records, list) and len(records) == len(SERVICES), "expected exactly four project containers")
    seen_ids, seen_services = set(), set()
    for row in records:
        require(isinstance(row, dict) and set(row) == {"id", "project", "service", "status", "running", "health"},
                "malformed stack container record")
        identifier, service = row["id"], row["service"]
        require(isinstance(identifier, str) and CONTAINER_ID.fullmatch(identifier) and identifier not in seen_ids,
                "invalid or duplicate stack container ID")
        require(isinstance(service, str) and service in SERVICES and service not in seen_services,
                "unknown or duplicate stack service")
        require(row["project"] == project and row["status"] == "running" and row["running"] is True
                and row["health"] == "healthy", "stack container is foreign, stopped or unhealthy")
        seen_ids.add(identifier)
        seen_services.add(service)
    require(seen_services == SERVICES, "incomplete stack service set")


def docker_query(*args):
    try:
        return subprocess.check_output(["docker", *args], text=True, stderr=subprocess.DEVNULL)
    except subprocess.CalledProcessError:
        raise ValueError("unable to query isolated Docker project") from None


def capture_stack(current, role):
    project = stack_project(current, role)
    require(os.environ.get("PROJECT") == os.environ.get("COMPOSE_PROJECT_NAME") == project,
            "stack capture requested for a different project")
    # Enumerate all project members, including stopped and unexpected containers.
    ids = docker_query("container", "ls", "--all", "--quiet", "--no-trunc",
                       "--filter", f"label=com.docker.compose.project={project}").splitlines()
    require(len(ids) == len(SERVICES) and len(set(ids)) == len(ids) and all(CONTAINER_ID.fullmatch(x) for x in ids),
            "expected exactly four unique project container IDs")
    output = docker_query("container", "inspect", "--format", HEALTH_FORMAT, *ids)
    records = [json.loads(line, object_pairs_hook=reject_duplicate_keys) for line in output.splitlines()]
    report = {"schema": "foray-compose-health/1", "identity": current, "project": project, "containers": records}
    validate_stack(report, current, role)
    require({row["id"] for row in records} == set(ids), "stack inventory changed during inspection")
    return report


def release(directory):
    current = identity()
    launch = f"commit={current['sha']} ref={current['ref']} run={current['run_id']} attempt={current['run_attempt']}"
    baseline = os.environ['BASELINE_SHA']
    require(object_id(baseline) and baseline != current['sha'], "invalid previous revision")
    required = ('version-manifest.txt', 'rollback-images.txt', 'container-health.json', 'recovery-drill.log',
                'rollback-drill.log', 'release-drill-console.log', 'metadata-check.log', 'schema.diff', 'data.diff')
    files = {name: directory / name for name in required}
    require(all(path.is_file() and not path.is_symlink() for path in files.values()), "release evidence missing or invalid")
    contents = {name: path.read_text(encoding='utf-8') for name, path in files.items()}
    require(all(contents[name] for name in required[:-2]) and all(not contents[name] for name in required[-2:]),
            "required release record is empty or restore diff is nonempty")
    ids = dict(line.split('=', 1) for line in contents['rollback-images.txt'].splitlines())
    require(ids['baseline_sha'] == ids['previous_image_revision'] == baseline
            and ids['current_sha'] == ids['new_image_revision'] == current['sha']
            and ids['previous_image_id'] == ids['previous_image_digest']
            and ids['new_image_id'] == ids['new_image_digest']
            and ids['previous_image_id'] != ids['new_image_id']
            and all(re.fullmatch(r'sha256:[0-9a-f]{64}', ids[k]) for k in ('previous_image_id', 'new_image_id')),
            "release image/revision evidence mismatch")
    manifest = contents['version-manifest.txt'].splitlines()
    require(manifest[0] == launch and f'baseline_sha={baseline} previous_image={ids["previous_image_id"]}' in manifest[1],
            "release manifest belongs to another attempt or previous image")
    validate_stack(json.loads(contents['container-health.json'], object_pairs_hook=reject_duplicate_keys), current, 'verify')
    require(all('DRILL_OK：' in contents[name].splitlines()[-1] for name in ('recovery-drill.log', 'release-drill-console.log'))
            and all(token in contents['recovery-drill.log'] for token in ('恢复核对通过', '迁移往返通过', '失败注入命中', '最终恢复通过'))
            and '回滚演练完成' in contents['rollback-drill.log'], "release evidence missing final successful drill/rollback")
    return {"identity": current, "files": {name: digest(path) for name, path in files.items()}}


def main():
    parser = argparse.ArgumentParser()
    cmd = parser.add_subparsers(dest="command", required=True)
    suite = cmd.add_parser("junit")
    suite.add_argument("mode", choices=("ordinary", "full"))
    suite.add_argument("--reports", type=Path, default=Path("."))
    suite.add_argument("--source", type=Path, default=Path("."))
    tap = cmd.add_parser("tap")
    tap.add_argument("path", type=Path)
    tap.add_argument("--source", type=Path, default=Path("foray-ui/tests/interaction.test.mjs"))
    index = cmd.add_parser("acceptance")
    index.add_argument("path", type=Path)
    cmd.add_parser("release").add_argument("directory", type=Path)
    cmd.add_parser("capture-stack").add_argument("role", choices=("qa", "verify"))
    for verb in ("seal", "check"):
        sub = cmd.add_parser(verb)
        sub.add_argument("kind", choices=BUILD_PARAMS)
        sub.add_argument("directory", type=Path)
        if verb == "seal":
            sub.add_argument("toolchain", type=Path)
    a = parser.parse_args()
    if a.command == "junit":
        result = junit(a.reports, a.source, a.mode == "full")
    elif a.command == "tap":
        result = node_tap(a.path, a.source)
    elif a.command == "acceptance":
        result = acceptance(a.path)
    elif a.command == "release":
        result = release(a.directory)
    elif a.command == "capture-stack":
        require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted",
                "stack capture requires a GitHub-hosted ephemeral runner")
        result = capture_stack(identity(), a.role)
    else:
        result = artifact(a.command, a.kind, a.directory, getattr(a, "toolchain", None))
    print(json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True))


if __name__ == "__main__":
    try:
        main()
    except (TypeError, ValueError, KeyError, OSError, ET.ParseError, zipfile.BadZipFile) as exc:
        sys.exit(f"Foray evidence rejected: {exc}")
