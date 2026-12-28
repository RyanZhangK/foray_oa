#!/usr/bin/env bash
# GitHub-hosted ephemeral runner only. Run at repository root.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted && "${GITHUB_RUN_ID:-}" =~ ^[0-9]+$ && "${GITHUB_RUN_ATTEMPT:-}" =~ ^[0-9]+$ ]] || { echo "requires a GitHub-hosted ephemeral runner" >&2; exit 1; }

# Only typed, allowlisted metadata: never dump inspect, health output or logs.
mysql_diagnostic() {
  python3 - <<'DIAG'
import json, os, re, subprocess
project = os.environ.get("PROJECT", "")
if not re.fullmatch(r"foray-(qa|verify)-[0-9]+-[0-9]+", project):
    raise SystemExit("mysql diagnostic: invalid isolated project")
def query(args):
    p = subprocess.run(["docker", *args], capture_output=True, text=True)
    if p.returncode:
        raise ValueError("unavailable")
    return p.stdout
try:
    cid = query(["compose", "-p", project, "--env-file", os.environ["ENV_FILE"], "ps", "-a", "--no-trunc", "-q", "mysql"]).strip()
    if not re.fullmatch(r"[a-f0-9]{64}", cid):
        raise ValueError("identity")
    fmt = '{{json .Id}} {{json (index .Config.Labels "com.docker.compose.project")}} {{json (index .Config.Labels "com.docker.compose.service")}} {{json .State.Status}} {{json .State.ExitCode}} {{if .State.Health}}{{json .State.Health.Status}}{{else}}"none"{{end}}'
    decoder = json.JSONDecoder()
    rest = query(["inspect", "--format", fmt, cid]).strip()
    values = []
    while rest:
        value, end = decoder.raw_decode(rest)
        values.append(value)
        rest = rest[end:].lstrip()
    ident, owner, service, state, code, health = values
    if (ident != cid or owner != project or service != "mysql"
        or state not in {"created", "running", "paused", "restarting", "removing", "exited", "dead"}
        or type(code) is not int or not 0 <= code <= 255
        or health not in {"none", "starting", "healthy", "unhealthy"}):
        raise ValueError("metadata")
    print(f"mysql diagnostic: state={state} exit={code} health={health}")
except (ValueError, KeyError, OSError):
    print("mysql diagnostic: metadata unavailable or invalid")
DIAG
}

stack_identity() {
  stack_suffix="${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
  [[ ${PROJECT:-} == "foray-qa-$stack_suffix" && ${ENV_FILE:-} == "$PWD/.env.qa" \
    || ${PROJECT:-} == "foray-verify-$stack_suffix" && ${ENV_FILE:-} == "$PWD/.env.verify" ]] || {
    echo 'isolated stack project/env mismatch' >&2; exit 1;
  }
}

qa_db() {
  python3 -B docker/verify/qa/attachment_db.py "$1"
}

case "${1:-}" in
  database)
    NAME="foray-it-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
    DB="f6_it_${GITHUB_RUN_ID}_${GITHUB_RUN_ATTEMPT}"
    DB_USER="f6it_${GITHUB_RUN_ID}_${GITHUB_RUN_ATTEMPT}"
    ROOT_PW="$(openssl rand -hex 24)"
    DB_PASS="$(openssl rand -hex 24)"
    printf "FORAY_IT_MYSQL_NAME=%s\nFORAY_FUND_IT_CNF=%s\n" "$NAME" "$RUNNER_TEMP/fund-it-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}.cnf" >> "$GITHUB_ENV"
    docker run -d --name "$NAME" \
      -e MYSQL_ROOT_PASSWORD="$ROOT_PW" \
      -p 127.0.0.1:33306:3306 \
      mysql:8.0 \
      --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci >/dev/null
    READY=0
    for ((i=0; i<90; i++)); do
      # The image's bootstrap daemon uses --skip-networking. Do not confuse
      # its Unix socket with a ready final server accepting test connections.
      if docker exec -e MYSQL_PWD="$ROOT_PW" "$NAME" mysql --protocol=TCP -h127.0.0.1 -uroot -Nse 'SELECT 1' >/dev/null 2>&1; then READY=1; break; fi
      sleep 2
    done
    if [ "$READY" != 1 ]; then echo "isolated MySQL health timeout" >&2; exit 1; fi
    docker exec -e MYSQL_PWD="$ROOT_PW" "$NAME" mysql -uroot -e \
      "CREATE DATABASE \`$DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE USER '$DB_USER'@'%' IDENTIFIED BY '$DB_PASS'; GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, REFERENCES, INDEX, ALTER, CREATE TEMPORARY TABLES, LOCK TABLES ON \`$DB\`.* TO '$DB_USER'@'%'; FLUSH PRIVILEGES;"
    CNF="$RUNNER_TEMP/fund-it-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}.cnf"
    (
      umask 077
      printf 'user=%s\npassword=%s\nhost=%s\nport=%s\n' "$DB_USER" "$DB_PASS" "127.0.0.1" "33306" > "$CNF"
    )
    chmod 600 "$CNF"
    docker exec -e MYSQL_PWD="$DB_PASS" "$NAME" mysql --protocol=TCP -h127.0.0.1 -u"$DB_USER" "$DB" -Nse 'SELECT 1' >/dev/null
    echo "FORAY_FUND_IT_DB=$DB" >> "$GITHUB_ENV"
    echo "资金 IT 专用库 $DB 已创建（临时实例 $NAME:33306；凭据仅写入 runner 临时 CNF，不输出）"
    ;;
  database-cleanup)
    if [[ ${FORAY_IT_MYSQL_NAME:-} == "foray-it-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}" ]]; then docker rm -f "$FORAY_IT_MYSQL_NAME" >/dev/null; fi
    if [[ ${FORAY_FUND_IT_CNF:-} == "$RUNNER_TEMP/fund-it-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}.cnf" ]]; then rm -f -- "$FORAY_FUND_IT_CNF"; fi
    ;;
  start)
    stack_identity
    [[ ! -e "$ENV_FILE" && ! -L "$ENV_FILE" ]]
    if [[ $PROJECT == foray-qa-* ]]; then qa_db preflight; fi
    umask 077
    # Match mainline's public stage outputs even under a private credential umask.
    # Restrict the public mode to the four UP-only, generated init files.
    ( umask 022; python3 -B docker/verify/qa/api/oa_migrations.py stage )
    for unit in 10 11a 15 18; do
      staged="docker/mysql/init/zz-qa-${unit}.sql"
      [[ -f "$staged" && ! -L "$staged" ]]
      chmod 644 -- "$staged"
    done
    bash docker/fetch-platform-schema.sh
    (
      set -o noclobber
      {
        echo "FORAY_CONTAINER_PREFIX=${PROJECT}-"
        echo "FORAY_DB_NAME=foray_oa"
        echo "FORAY_DB_USERNAME=foray"
        echo "FORAY_DB_PASSWORD=$(openssl rand -hex 24)"
        echo "MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)"
        echo "FORAY_REDIS_PASSWORD=$(openssl rand -hex 24)"
        # 加密口令启动校验要求的 32 位 ASCII 十六进制；同栈恢复/重启复用同一 ENV_FILE，
        # 不打印、不写日志/证据，清理时随 ENV_FILE 删除
        echo "FORAY_ENCRYPTOR_PASSWORD=$(openssl rand -hex 16)"
        echo "FORAY_HTTP_BIND=127.0.0.1"
        echo "FORAY_HTTP_PORT=18080"
        echo "FORAY_SERVER_BIND=127.0.0.1"
        echo "FORAY_SERVER_PORT=48080"
        echo "FORAY_MYSQL_BIND=127.0.0.1"
        echo "FORAY_MYSQL_PORT=3307"
        echo "SPRING_PROFILES_ACTIVE=nas"
        echo "FORAY_XXL_JOB_ENABLED=false"
        echo "FORAY_IN_PROCESS_JOB_ENABLED=true"
        echo "DRILL_ADMIN_USERNAME=admin"
        # 仅临时隔离栈的一次性管理员口令：随机生成（12 字符，满足登录接口 4-16 位校验）、
        # 写入测试库后由演练脚本登录，不落日志/证据
        echo "DRILL_ADMIN_PASSWORD=$(openssl rand -hex 6)"
      } > "$ENV_FILE"
    )
    chmod 600 "$ENV_FILE"
    enc_count="$(grep -cE '^FORAY_ENCRYPTOR_PASSWORD=[0-9a-f]{32}$' "$ENV_FILE" || true)"
    if [ "$enc_count" != "1" ]; then
      echo "FORAY_ENCRYPTOR_PASSWORD 必须恰好为一行 32 位 ASCII 十六进制" >&2
      exit 1
    fi
    if [[ $PROJECT == foray-qa-* ]]; then
      qa_db create
      qa_db mysql-start
      qa_db pin
    else
      docker compose -p "$PROJECT" --env-file "$ENV_FILE" config -q
      if ! docker compose -p "$PROJECT" --env-file "$ENV_FILE" up -d --no-build --wait --wait-timeout 600; then
        mysql_diagnostic
        echo 'isolated Compose health failed' >&2
        exit 1
      fi
    fi
    if [[ $PROJECT == foray-qa-* ]]; then
      qa_db schema
    else
      # Fail before QA/release if init scripts were skipped or partially applied.
      # No DDL or re-import here: stage owns UP, QA owns later migration order.
      initialized=$(docker compose -p "$PROJECT" --env-file "$ENV_FILE" exec -T mysql sh -c \
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --no-defaults --protocol=socket --default-character-set=utf8mb4 -uroot -NB foray_oa -e "$1"' sh \
        "SELECT CONCAT_WS(':',
          (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('oa_notice_policy','oa_notice_receipt','oa_notice_file','foray_member_audit','foray_notify_event')),
          (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' AND COLUMN_NAME IN ('category','business_type','business_id','event_key')),
          (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')));" 2>/dev/null) || {
          mysql_diagnostic
          echo 'isolated initialization query failed' >&2; exit 1;
        }
      [[ "$initialized" == 5:4:2 ]] || { mysql_diagnostic; echo 'isolated notification schema incomplete' >&2; exit 1; }
    fi
    if [[ $PROJECT == foray-qa-* ]]; then
      qa_db app-start
      qa_db active
    fi
    ;;
  admin)
    DRILL_PASSWORD="$(sed -n 's/^DRILL_ADMIN_PASSWORD=//p' "$ENV_FILE" | head -1)"
    DB_NAME="$(sed -n 's/^FORAY_DB_NAME=//p' "$ENV_FILE" | head -1)"
    [ -n "$DRILL_PASSWORD" ] || { echo "缺少 DRILL_ADMIN_PASSWORD"; exit 1; }
    [ -n "$DB_NAME" ] || DB_NAME=foray_oa
    CRYPTO_JAR="$RUNNER_TEMP/spring-security-crypto.jar"
    python3 - "$RUNNER_TEMP/source-jar/foray-server.jar" "$CRYPTO_JAR" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as jar:
    paths = [n for n in jar.namelist() if n.startswith("BOOT-INF/lib/spring-security-crypto-") and n.endswith(".jar")]
    if len(paths) != 1:
        raise SystemExit("expected exactly one packaged Spring Security Crypto dependency")
    with open(sys.argv[2], "xb") as out:
        out.write(jar.read(paths[0]))
PY
    [ -n "$CRYPTO_JAR" ] || { echo "找不到 spring-security-crypto jar"; exit 1; }
    cat > "$RUNNER_TEMP/Bcrypt.java" <<'JAVA'
    import org.springframework.security.crypto.bcrypt.BCrypt;
    public class Bcrypt {
        public static void main(String[] args) {
            System.out.println(BCrypt.hashpw(System.getenv("DRILL_PASSWORD"), BCrypt.gensalt(10)));
        }
    }
JAVA
    HASH="$(DRILL_PASSWORD="$DRILL_PASSWORD" java -cp "$CRYPTO_JAR" "$RUNNER_TEMP/Bcrypt.java" | tr -d '\r\n')"
    case "$HASH" in
      '$2a$'*) ;;
      *) echo "bcrypt 生成失败"; exit 1 ;;
    esac
    printf "UPDATE system_users SET password='%s' WHERE id=1 AND deleted=0 LIMIT 1;\n" "$HASH" \
      | docker compose -p "$PROJECT" --env-file "$ENV_FILE" exec -T mysql sh -c \
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot "$1"' sh "$DB_NAME"
    echo "隔离演练管理员口令已随机化（仅写入临时测试库，不落日志/证据）" | tee artifacts/drill-admin-credential.log
    ;;
  browser)
    set -euo pipefail
    sudo apt-get update
    sudo apt-get install -y default-mysql-client fonts-noto-cjk poppler-utils
    if ! command -v google-chrome >/dev/null 2>&1 \
      && ! command -v google-chrome-stable >/dev/null 2>&1 \
      && ! command -v chromium >/dev/null 2>&1 \
      && ! command -v chromium-browser >/dev/null 2>&1; then
      curl -fsSL -o /tmp/google-chrome.deb https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb
      sudo apt-get install -y /tmp/google-chrome.deb
    fi
    mysql --version
    if command -v google-chrome >/dev/null 2>&1; then CHROME_BIN="$(command -v google-chrome)"
    elif command -v google-chrome-stable >/dev/null 2>&1; then CHROME_BIN="$(command -v google-chrome-stable)"
    elif command -v chromium >/dev/null 2>&1; then CHROME_BIN="$(command -v chromium)"
    else CHROME_BIN="$(command -v chromium-browser)"; fi
    "$CHROME_BIN" --version
    echo "BROWSER_CHROME_BIN=$CHROME_BIN" >> "$GITHUB_ENV"
    ;;
  source-images)
    # Optional image Cmd may be omitted by Docker; required runtime entrypoints
    # and the UI command still have to match the source Dockerfiles exactly.
    python3 - <<'IMAGES'
import json, re, subprocess
refs = ["foray-oa:verify", "foray-oa-ui:verify"]
fmt = '{{json .Id}} {{json .Config.Entrypoint}} {{json (index .Config "Cmd")}}'
expected = [
    ["sh", "-c", "exec java $JAVA_OPTS -jar /app/foray-server.jar --spring.profiles.active=${SPRING_PROFILES_ACTIVE:-nas}"],
    ["/docker-entrypoint.sh"],
]
for ref, entrypoint in zip(refs, expected, strict=True):
    p = subprocess.run(["docker", "image", "inspect", "--format", fmt, ref], capture_output=True, text=True)
    if p.returncode:
        raise SystemExit("source image inspection failed")
    try:
        rest, values, decoder = p.stdout.strip(), [], json.JSONDecoder()
        while rest:
            value, end = decoder.raw_decode(rest)
            values.append(value)
            rest = rest[end:].lstrip()
        ident, actual, cmd = values
        if (not isinstance(ident, str) or not re.fullmatch(r"sha256:[a-f0-9]{64}", ident)
            or actual != entrypoint
            or (cmd not in (None, []) if ref == refs[0] else cmd != ["nginx", "-g", "daemon off;"])):
            raise ValueError("invalid source runtime")
    except (ValueError, TypeError):
        raise SystemExit("source image runtime contract mismatch")
    print(f"source image verified: {ref} {ident}")
IMAGES
    ;;
  image-ids)
    python3 - <<'PY'
import json, os, re, subprocess
refs = ["foray-oa-server:local", "foray-oa-ui:local"]
sha = os.environ.get("GITHUB_SHA", "")
if not re.fullmatch(r"[a-f0-9]{40}", sha) or sha == "0" * 40:
    raise SystemExit("invalid checkout SHA for current image identity")
try:
    images = json.loads(subprocess.check_output(["docker", "image", "inspect", *refs], stderr=subprocess.DEVNULL))
except (OSError, subprocess.CalledProcessError, ValueError):
    raise SystemExit("current image inspection failed") from None
if not isinstance(images, list) or len(images) != len(refs):
    raise SystemExit("unexpected current image count")
records, ids = {}, set()
for name, image in zip(refs, images, strict=True):
    try:
        revision = image["Config"]["Labels"]["org.opencontainers.image.revision"]
        tags, ident = image["RepoTags"], image["Id"]
    except (KeyError, TypeError):
        raise SystemExit(f"missing current image identity: {name}") from None
    if revision != sha or not isinstance(tags, list) or not all(isinstance(tag, str) for tag in tags) or name not in tags:
        raise SystemExit(f"current image revision or tag mismatch: {name}")
    if not isinstance(ident, str) or not re.fullmatch(r"sha256:[a-f0-9]{64}", ident) or ident in ids:
        raise SystemExit(f"invalid or duplicate current image ID: {name}")
    ids.add(ident)
    records[name] = {"id": ident, "revision": revision}
print(json.dumps(records, sort_keys=True))
PY
    ;;
  load-images)
    dir="$RUNNER_TEMP/current-images"
    python3 docker/verify/ci/evidence.py check images "$dir" | tee -a "$GITHUB_STEP_SUMMARY"
    docker image load -i "$dir/current-images.tar.gz"
    bash "$0" image-ids | diff -u "$dir/images.json" -
    ;;
  previous)
    [[ ${BASELINE_SHA:-} == bc0a7edbf59844dcb1781e8bf564694d18695193 ]]
    [[ ${PREVIOUS_IMAGE_TAG:-} == foray-oa-server:verify-previous ]]
    [[ "$(git rev-parse "$BASELINE_SHA^{commit}")" == "$BASELINE_SHA" && "$BASELINE_SHA" != "$GITHUB_SHA" ]]
    git merge-base --is-ancestor "$BASELINE_SHA" "$GITHUB_SHA"
    previous="$RUNNER_TEMP/foray-previous-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
    [[ ! -e $previous && ! -L $previous ]]
    git worktree add --detach "$previous" "$BASELINE_SHA"
    [[ "$(git -C "$previous" rev-parse HEAD)" == "$BASELINE_SHA" ]]
    utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    docker build --build-arg BUILD_REVISION="$BASELINE_SHA" --build-arg BUILD_TIME="$utc" -t "$PREVIOUS_IMAGE_TAG" "$previous"
    prev_id=$(docker image inspect --format '{{.Id}}' "$PREVIOUS_IMAGE_TAG")
    [[ "$prev_id" =~ ^sha256:[a-f0-9]{64}$ && "$prev_id" != "$(docker image inspect --format '{{.Id}}' foray-oa-server:local)" ]]
    [[ "$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$PREVIOUS_IMAGE_TAG")" == "$BASELINE_SHA" ]]
    {
      echo "commit=$GITHUB_SHA ref=$GITHUB_REF run=$GITHUB_RUN_ID attempt=$GITHUB_RUN_ATTEMPT"
      echo "timestamp=$utc baseline_sha=$BASELINE_SHA previous_image=$prev_id"
      for input in "$RUNNER_TEMP/source-jar/manifest.json" "$RUNNER_TEMP/source-dist/manifest.json" \
          "$RUNNER_TEMP/current-images/manifest.json" .env.example .env.nas.example docker-compose.yml docker-compose.nas.yml; do
        sha256sum "$input"
      done
      bash "$0" image-ids
      sha256sum sql/mysql/{foray_attendance_rule_grades,foray_attendance_week_team_menu,foray_procurement_reconcile,oa-{10,15,18}-{up,down}}.sql \
        yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-{up,down}.sql
    } > "$EVIDENCE_DIR/version-manifest.txt"
    ;;
  previous-cleanup)
    previous="$RUNNER_TEMP/foray-previous-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
    if [[ -d $previous && ! -L $previous ]]; then
      [[ "$(git -C "$previous" rev-parse HEAD)" == "$BASELINE_SHA" ]]
      git worktree remove "$previous"
    fi
    ;;
  mysql-diagnostic)
    mysql_diagnostic
    ;;
  stack-status)
    stack_identity
    if [[ $PROJECT == foray-qa-* ]]; then
      qa_db status
    elif [[ -f $ENV_FILE ]]; then
      mysql_diagnostic
      docker compose -p "$PROJECT" --env-file "$ENV_FILE" ps -a
      for svc in mysql redis server ui; do
        cid="$(docker compose -p "$PROJECT" --env-file "$ENV_FILE" ps -q "$svc")"
        if [[ -n $cid ]]; then docker inspect -f '{{.Name}} status={{.State.Status}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}} image={{.Config.Image}}' "$cid"; fi
      done
    fi
    ;;
  stop)
    stack_identity
    if [[ $PROJECT == foray-qa-* ]]; then
      qa_db stop
    elif [[ -f $ENV_FILE && ! -L $ENV_FILE ]]; then
      docker compose -p "$PROJECT" --env-file "$ENV_FILE" down -v --remove-orphans
      rm -f -- "$ENV_FILE"
    fi
    ;;
  *) echo "use database|database-cleanup|start|admin|browser|stack-status|stop" >&2; exit 2 ;;
esac
