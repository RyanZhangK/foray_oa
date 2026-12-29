#!/usr/bin/env python3
"""Hosted QA-only attachment store setup and read-only proof. Never print SQL or raw Docker/MySQL output."""
from functools import lru_cache
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import stat
import subprocess
import sys

ROOT = Path(__file__).absolute().parents[3]
ORIGIN = 'http://127.0.0.1:48080'
UI_ORIGIN = 'http://127.0.0.1:18080'
DB_CLASS = 'cn.iocoder.yudao.module.infra.framework.file.core.client.db.DBFileClientConfig'
S3_CLASS = 'cn.iocoder.yudao.module.infra.framework.file.core.client.s3.S3FileClientConfig'
SERVICES = ('mysql', 'redis', 'server', 'ui')
VOLUMES = ('mysql-data', 'redis-data')
DOCKER_HOST = 'unix:///var/run/docker.sock'
PORTS = {'mysql': ('3306/tcp', '3307'), 'server': ('48080/tcp', '48080'), 'ui': ('80/tcp', '18080')}
IDENT = re.compile(r'[a-f0-9]{64}')


class ContractError(Exception):
    pass


def require(ok):
    if not ok:
        raise ContractError()


def canonical(path):
    return path.is_absolute() and path.resolve() == path


def private_file(path):
    s = path.lstat()
    require(stat.S_ISREG(s.st_mode) and s.st_nlink == 1 and s.st_uid == os.geteuid()
            and stat.S_IMODE(s.st_mode) == 0o600)
    return path.read_bytes()


class Stack:
    def __init__(self):
        e = os.environ
        run, attempt = e.get('GITHUB_RUN_ID', ''), e.get('GITHUB_RUN_ATTEMPT', '')
        require(e.get('GITHUB_ACTIONS') == 'true' and e.get('RUNNER_ENVIRONMENT') == 'github-hosted'
                and re.fullmatch(r'[0-9]+', run) and re.fullmatch(r'[0-9]+', attempt))
        self.project = f'foray-qa-{run}-{attempt}'
        self.env_file = ROOT / '.env.qa'
        self.compose_file = ROOT / 'docker-compose.yml'
        temp = Path(e.get('RUNNER_TEMP', ''))
        self.owner = temp / f'{self.project}.json'
        require(e.get('GITHUB_WORKSPACE') == str(ROOT) and canonical(ROOT)
                and canonical(temp) and temp.is_dir() and canonical(self.compose_file) and self.compose_file.is_file()
                and canonical(self.env_file)
                and all(canonical(ROOT / p) for p in ('logs', 'docker/mysql/init'))
                and e.get('PROJECT') == self.project and e.get('ENV_FILE') == str(self.env_file))
        self.fixed = {
            'COMPOSE_PROJECT_NAME': self.project, 'COMPOSE_FILE': str(self.compose_file),
            'FORAY_CONTAINER_PREFIX': self.project + '-', 'FORAY_DB_NAME': 'foray_oa',
            'FORAY_DB_USERNAME': 'foray', 'FORAY_HTTP_BIND': '127.0.0.1', 'FORAY_HTTP_PORT': '18080',
            'FORAY_SERVER_BIND': '127.0.0.1', 'FORAY_SERVER_PORT': '48080',
            'FORAY_MYSQL_BIND': '127.0.0.1', 'FORAY_MYSQL_PORT': '3307', 'SPRING_PROFILES_ACTIVE': 'nas',
            'FORAY_XXL_JOB_ENABLED': 'false', 'FORAY_IN_PROCESS_JOB_ENABLED': 'true',
        }
        self.cli_config = temp / f'{self.project}.docker'
        require(canonical(self.cli_config))
        self.targets = self.fixed | {
            'FORAY_API_URL': ORIGIN, 'FORAY_UI_URL': UI_ORIGIN, 'QA_API_BASE': ORIGIN + '/admin-api',
            'QA_DB_HOST': '127.0.0.1', 'QA_DB_PORT': PORTS['mysql'][1], 'QA_DB_NAME': 'foray_oa',
            'QA_DB_USER': 'root', 'FORAY_DB_HOST': 'mysql', 'FORAY_DB_PORT': '3306', 'FORAY_UI_PORT': PORTS['ui'][1],
            'QA_REDIS_DB': '0', 'FORAY_REDIS_DATABASE': '0',
            'DOCKER_HOST': DOCKER_HOST, 'DOCKER_CONFIG': str(self.cli_config),
            # Oracle mysql reads login paths even with --no-defaults; MariaDB ignores this variable.
            'MYSQL_TEST_LOGIN_FILE': '/dev/null',
        }
        require(all(key not in e or e[key] == value for key, value in self.targets.items()))
        absent = {'FORAY_PLATFORM_SQL_URL', 'FORAY_PLATFORM_SQL_SHA256', 'FORAY_XXL_JOB_ACCESS_TOKEN',
                  'QA_MYSQL_BIN', 'QA_DB_PASSWORD', 'QA_REDIS_HOST', 'QA_REDIS_PORT', 'QA_REDIS_BIN',
                  'QA_REDIS_PASSWORD', 'MYSQL_HOME', 'MYSQL_TCP_PORT', 'MYSQL_UNIX_PORT', 'MYSQL_PWD',
                  'FORAY_REDIS_HOST', 'FORAY_REDIS_PORT', 'NODE_USE_ENV_PROXY'}
        require(not any(k not in self.targets and (k.startswith(('COMPOSE_', 'DOCKER_')) or k in absent
                    or k.lower() in {'http_proxy', 'https_proxy', 'all_proxy'}) for k in e)
                and canonical(ROOT / 'docker/mysql/init/00-yudao-schema.sql'))
        self.secret_lengths = {'FORAY_DB_PASSWORD': 48, 'MYSQL_ROOT_PASSWORD': 48,
                               'FORAY_REDIS_PASSWORD': 48, 'FORAY_ENCRYPTOR_PASSWORD': 32,
                               'DRILL_ADMIN_PASSWORD': 12}
        # Bypass ambient contexts and Compose interpolation. Do not pass credentials in argv/env to Docker.
        self.docker_env = {k: e[k] for k in ('PATH', 'HOME') if k in e}
        require(not os.path.lexists(self.cli_config))

    def docker(self, *args, sql=None, timeout=30):
        p = subprocess.run(['docker', '--host', DOCKER_HOST, '--config', str(self.cli_config), *args],
                           input=sql, text=True, capture_output=True, cwd=ROOT, env=self.docker_env, timeout=timeout)
        require(p.returncode == 0)
        return p.stdout.strip()

    def compose(self, *args, timeout=30):
        return self.docker('compose', '-p', self.project, '--env-file', str(self.env_file),
                           '-f', str(self.compose_file), *args, timeout=timeout)

    def read_env(self):
        data = private_file(self.env_file)
        values = {}
        for line in data.decode('ascii').splitlines():
            key, value = line.split('=', 1)
            require(key not in values)
            values[key] = value
        fixed = {k: v for k, v in self.fixed.items() if not k.startswith('COMPOSE_')} | {'DRILL_ADMIN_USERNAME': 'admin'}
        require(set(values) == fixed.keys() | self.secret_lengths.keys()
                and all(values[k] == v for k, v in fixed.items())
                and all(re.fullmatch(r'[a-f0-9]{%s}' % n, values[k]) for k, n in self.secret_lengths.items()))
        require(all(k not in os.environ or os.environ[k] == values[k] for k in self.secret_lengths))
        return values, hashlib.sha256(data).hexdigest()

    def env_digest(self):
        return self.read_env()[1]

    def qa_targets(self, record):
        # Verify actual active host publications, not just dotenv/Compose intent.
        for service, cid in record['services'].items():
            fmt = '{{.State.Status}}|{{json .NetworkSettings.Ports}}'
            state, raw = self.docker('inspect', '--format', fmt, cid).split('|', 1)
            require(state == 'running')
            published = {key: bindings for key, bindings in (json.loads(raw) or {}).items() if bindings}
            expected = {}
            if service in PORTS:
                port, host = PORTS[service]
                expected[port] = [{'HostIp': '127.0.0.1', 'HostPort': host}]
            require(published == expected)
        values, digest = self.read_env()
        require(record['env'] == digest)
        return values | self.targets

    def names(self):
        label = f'label=com.docker.compose.project={self.project}'
        containers = self.docker('ps', '-aq', '--no-trunc', '--filter', label).splitlines()
        volumes = self.docker('volume', 'ls', '-q', '--filter', label).splitlines()
        networks = self.docker('network', 'ls', '-q', '--no-trunc', '--filter', label).splitlines()
        return containers, volumes, networks

    def preflight(self):
        require(not os.path.lexists(self.env_file) and not os.path.lexists(self.owner))
        self.require_no_resources()

    def require_no_resources(self):
        require(not any(self.names()))
        for service in SERVICES:
            require(not self.docker('ps', '-aq', '--filter', f'name=^/{self.project}-{service}$'))
        for volume in VOLUMES:
            require(not self.docker('volume', 'ls', '-q', '--filter', f'name=^{self.project}_{volume}$'))
        require(not self.docker('network', 'ls', '-q', '--filter', f'name=^{self.project}_default$'))

    def inventory(self, initial=False):
        containers, volumes, networks = self.names()
        require(len(containers) == 4 and all(IDENT.fullmatch(v) for v in containers)
                and sorted(volumes) == sorted(f'{self.project}_{v}' for v in VOLUMES)
                and len(networks) == 1 and IDENT.fullmatch(networks[0]))
        services = {}
        for cid in containers:
            fmt = ('{{.Id}}|{{.Name}}|{{index .Config.Labels "com.docker.compose.project"}}|'
                   '{{index .Config.Labels "com.docker.compose.service"}}|'
                   '{{index .Config.Labels "com.docker.compose.project.working_dir"}}|'
                   '{{index .Config.Labels "com.docker.compose.project.config_files"}}|{{.State.Status}}|'
                   '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Type}}:{{.Name}}{{end}}{{end}}')
            ident, name, owner, service, cwd, config, state, mount = self.docker('inspect', '--format', fmt, cid).split('|')
            require(ident == cid and owner == self.project and service in SERVICES and service not in services
                    and name == f'/{self.project}-{service}' and cwd == str(ROOT) and config == str(self.compose_file)
                    and (not initial or state == 'created')
                    and (service != 'mysql' or mount == f'volume:{self.project}_mysql-data'))
            services[service] = cid
        for volume in VOLUMES:
            fmt = '{{.Driver}}|{{index .Labels "com.docker.compose.project"}}|{{index .Labels "com.docker.compose.volume"}}|{{.CreatedAt}}|{{len .Options}}'
            name = f'{self.project}_{volume}'
            driver, project, purpose, created, options = self.docker('volume', 'inspect', '--format', fmt, name).split('|')
            require((driver, project, purpose, options) == ('local', self.project, volume, '0')
                    and re.fullmatch(r'[0-9T:+.Z-]+', created))
            volumes[volumes.index(name)] = f'{name}|{created}'
        fmt = '{{.Name}}|{{index .Labels "com.docker.compose.project"}}|{{index .Labels "com.docker.compose.network"}}'
        require(self.docker('network', 'inspect', '--format', fmt, networks[0]) == f'{self.project}_default|{self.project}|default')
        return {'root': str(ROOT), 'env': self.env_digest(), 'services': services,
                'volumes': sorted(volumes), 'network': networks[0]}

    def create(self):
        # No service has started here. Only record a complete fresh resource set;
        # on partial creation the disposable VM owns cleanup, not an unproven down -v.
        require(not os.path.lexists(self.owner))
        self.require_no_resources()
        self.env_digest()
        self.compose('create', '--no-build', timeout=300)
        record = self.inventory(initial=True)
        fd = os.open(self.owner, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, 'w') as f:
            json.dump(record, f)

    def ownership(self):
        record = json.loads(private_file(self.owner))
        require(record == self.inventory())
        return record

    def owned(self):
        return self.ownership()['services']['mysql']

    def assert_health(self, cid, *, before_java=False):
        require(self.docker('inspect', '--format', '{{.State.Status}}|{{.State.Health.Status}}', cid) == 'running|healthy')
        if before_java:
            for name in ('server', 'ui', 'redis'):
                require(self.docker('inspect', '--format', '{{.State.Status}}', f'{self.project}-{name}') == 'created')
        require(self.mysql(cid, 'SELECT DATABASE(), 1;', tcp=True) == 'foray_oa\t1')

    def mysql(self, cid, sql, *, tcp=False):
        return self.docker('exec', '-i', cid, 'sh', '-c',
                           'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --no-defaults --batch --skip-column-names --default-character-set=utf8mb4 -uroot "$@" foray_oa',
                           'sh', *(['--protocol=TCP', '-h127.0.0.1'] if tcp else ['--protocol=socket']), sql=sql)

    def status(self):
        self.owned()
        for service in SERVICES:
            fmt = '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}'
            state, health = self.docker('inspect', '--format', fmt, f'{self.project}-{service}').split('|')
            require(state in {'created', 'running', 'paused', 'restarting', 'removing', 'exited', 'dead'}
                    and health in {'none', 'starting', 'healthy', 'unhealthy'})
            print(f'qa attachment db: {service}={state}/{health}')

    def stop(self):
        if not os.path.lexists(self.owner):
            return  # A rejected preflight never grants deletion authority.
        self.owned()
        self.compose('down', '-v', timeout=120)
        require(not any(self.names()))
        self.owner.unlink()
        self.env_file.unlink()


# Keep the validated write predicate in the same SQL transaction as the update.
# MySQL's batch client exits and rolls back on errors (no --force, no DDL).
DB_VALID = f"""(id=4 AND storage=1 AND deleted=b'0' AND
  CASE WHEN JSON_VALID(config) THEN JSON_LENGTH(config)=2
    AND BINARY JSON_UNQUOTE(JSON_EXTRACT(config,'$.\"@class\"'))=BINARY '{DB_CLASS}'
    AND JSON_TYPE(JSON_EXTRACT(config,'$.domain'))='STRING'
    AND LENGTH(JSON_UNQUOTE(JSON_EXTRACT(config,'$.domain')))>0 ELSE FALSE END)"""
S3_VALID = f"""(id=22 AND storage=20 AND deleted=b'0' AND
  CASE WHEN JSON_VALID(config) THEN
    BINARY JSON_UNQUOTE(JSON_EXTRACT(config,'$.\"@class\"'))=BINARY '{S3_CLASS}'
    ELSE FALSE END)"""
TABLES_VALID = """(SELECT COUNT(*)=3 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
  AND TABLE_NAME IN ('infra_file_config','infra_file','infra_file_content') AND ENGINE='InnoDB')"""
MASTER_COUNT = "SUM(CASE WHEN master=b'1' THEN 1 ELSE 0 END)=1"
# Remove all other client definitions (including already-deleted rows) in this disposable DB.
# A getFileClient(configId) lookup for a seeded external ID now cannot build a client.
ACTIVE = f"""COALESCE({TABLES_VALID} AND COUNT(*)=1 AND {MASTER_COUNT}
  AND SUM(CASE WHEN {DB_VALID} AND master=b'1'
    AND BINARY JSON_UNQUOTE(JSON_EXTRACT(config,'$.domain'))=BINARY '{ORIGIN}' THEN 1 ELSE 0 END)=1,0)"""
ACTIVE_SQL = f'SELECT {ACTIVE} FROM infra_file_config;'
PIN_SQL = f"""START TRANSACTION;
SELECT COUNT(*) INTO @qa_rows FROM infra_file_config FOR UPDATE;
SELECT COALESCE(DATABASE()='foray_oa' AND {TABLES_VALID} AND {MASTER_COUNT}
  AND SUM(CASE WHEN deleted=b'0' AND storage=1 THEN 1 ELSE 0 END)=1
  AND SUM(CASE WHEN {S3_VALID} AND master=b'1' THEN 1 ELSE 0 END)=1
  AND SUM(CASE WHEN {DB_VALID} AND master=b'0' THEN 1 ELSE 0 END)=1,0)
  INTO @qa_valid FROM infra_file_config;
DELETE FROM infra_file_config WHERE @qa_valid=1 AND id<>4;
UPDATE infra_file_config SET master=b'1', config=JSON_OBJECT('@class','{DB_CLASS}','domain','{ORIGIN}')
  WHERE @qa_valid=1 AND id=4;
SELECT {ACTIVE} INTO @qa_active FROM infra_file_config;
COMMIT;
SELECT @qa_valid AND @qa_active;
"""


def proof_sql(voucher, app, purchase):
    # Exactly three bounded signed-long positive decimals from stdin, no filenames or untrusted SQL.
    for value in (voucher, app, purchase):
        require(re.fullmatch(r'[1-9][0-9]{0,18}', value) and int(value) <= 2**63 - 1)
    # Correlation is by primary keys and byte-exact URL/path. Counts cover duplicate rows
    # even if only one candidate happens to be on the DB backend or contain a valid PDF.
    return f"""WITH voucher AS (
  SELECT v.file_url,v.file_size,v.content_type FROM foray_procurement_fund_voucher v
  JOIN foray_procurement_purchase p ON p.id=v.biz_id
  WHERE v.id={voucher} AND p.id={purchase} AND v.application_id={app} AND p.application_id={app}
    AND v.tenant_id=1 AND p.tenant_id=1 AND v.deleted=0 AND p.deleted=0
    AND BINARY v.biz_type=BINARY 'PURCHASE' AND v.uploader_user_id=9101 AND p.purchaser_user_id=9101
), meta AS (
  SELECT f.config_id,f.path,f.size,f.type,v.file_size,v.content_type FROM infra_file f
  JOIN voucher v ON BINARY f.url=BINARY v.file_url WHERE f.deleted=b'0'
), payload AS (
  SELECT COALESCE(m.config_id=4 AND m.size=m.file_size AND m.size=OCTET_LENGTH(c.content)
    AND BINARY m.type=BINARY 'application/pdf' AND BINARY m.content_type=BINARY 'application/pdf'
    AND LEFT(c.content,5)=X'255044462D',0) AS valid
  FROM infra_file_content c JOIN meta m ON c.config_id=m.config_id AND BINARY c.path=BINARY m.path
  WHERE c.deleted=b'0'
)
SELECT (SELECT COUNT(*)=1 FROM voucher) AND (SELECT COUNT(*)=1 FROM meta)
  AND (SELECT COUNT(*)=1 AND COALESCE(MIN(valid),0)=1 FROM payload);
"""


SCHEMA_SQL = """SELECT CONCAT_WS(':',
          (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('oa_notice_policy','oa_notice_receipt','oa_notice_file','foray_member_audit','foray_notify_event')),
          (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' AND COLUMN_NAME IN ('category','business_type','business_id','event_key')),
          (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='system_notify_message' AND INDEX_NAME IN ('uk_notify_msg_event','idx_notify_msg_category')));"""


def verified_targets(stack):
    record = stack.ownership()
    targets = stack.qa_targets(record)
    cid = record['services']['mysql']
    stack.assert_health(cid)
    require(stack.mysql(cid, ACTIVE_SQL) == '1')
    return targets, cid


class QARedirectRejected(ValueError):
    pass


def qa_urlopen(request, *, timeout):
    """Open only the attested admin API origin, without proxy or redirects."""
    from urllib.parse import urlsplit
    from urllib.request import HTTPRedirectHandler, ProxyHandler, build_opener
    from urllib.error import HTTPError

    class RejectRedirect(HTTPRedirectHandler):
        def http_error_302(self, req, fp, code, msg, headers):
            fp.close()
            raise QARedirectRejected('QA HTTP redirect rejected')

        http_error_301 = http_error_303 = http_error_307 = http_error_308 = http_error_302

    require_qa_targets()
    parts = urlsplit(request.full_url)
    if f'{parts.scheme}://{parts.netloc}' != ORIGIN or request.has_header('Host'):
        raise QARedirectRejected('QA HTTP target rejected')
    try:
        return build_opener(ProxyHandler({}), RejectRedirect()).open(request, timeout=timeout)
    except HTTPError as exc:
        # Includes redirects without Location and malformed Location values that
        # urllib rejects before it calls redirect_request.
        if 300 <= exc.code < 400:
            exc.close()
            raise QARedirectRejected('QA HTTP redirect rejected') from None
        raise


@lru_cache(maxsize=1)
def require_qa_targets():
    """Lazy guard for direct QA Python callers; imports and offline checks stay pure."""
    try:
        targets, _ = verified_targets(Stack())
        # Public targets have matching defaults; credentials/Compose metadata must
        # already be passed by the vetted Bash entry for directly imported clients.
        for key in ('MYSQL_ROOT_PASSWORD', 'FORAY_REDIS_PASSWORD', 'DOCKER_HOST', 'DOCKER_CONFIG',
                    'COMPOSE_PROJECT_NAME', 'COMPOSE_FILE', 'MYSQL_TEST_LOGIN_FILE'):
            require(os.environ.get(key) == targets[key])
    except (ContractError, OSError, ValueError, TypeError, AttributeError, KeyError, RuntimeError, subprocess.SubprocessError):
        raise SystemExit('qa attachment db: client targets unavailable') from None


def active_master():
    try:
        verified_targets(Stack())
        return True
    except (ContractError, OSError, ValueError, TypeError, AttributeError, KeyError, RuntimeError, subprocess.SubprocessError):
        return False


def main():
    stage = 'identity'
    try:
        require(len(sys.argv) == 2 and sys.argv[1] in {'preflight', 'create', 'mysql-start', 'app-start', 'pin', 'active', 'proof', 'schema', 'status', 'stop', 'entry-check', 'entry-env'})
        action = sys.argv[1]
        stack = Stack()
        stage = action
        if action == 'preflight':
            stack.preflight()
        elif action == 'create':
            stack.create()
        elif action == 'stop':
            stack.stop()
        elif action == 'status':
            stack.status()
        elif action in {'entry-check', 'entry-env'}:
            targets, _ = verified_targets(stack)
            if action == 'entry-env':
                # Private pipe to attachment_env.sh, never tee/log this payload.
                print('\n'.join(f'export {key}={shlex.quote(value)}' for key, value in targets.items()))
                return 0
        elif action in {'active', 'proof'}:
            _, cid = verified_targets(stack)
            if action == 'proof':
                args = sys.stdin.read(64).split()
                require(len(args) == 3)
                require(stack.mysql(cid, proof_sql(*args)) == '1')
        else:
            cid = stack.owned()
            if action == 'mysql-start':
                stack.compose('up', '-d', '--no-build', '--no-recreate', '--wait', '--wait-timeout', '600', 'mysql', timeout=630)
            else:
                stack.assert_health(cid, before_java=action in {'pin', 'app-start'})
                if action == 'pin':
                    require(stack.mysql(cid, PIN_SQL) == '1')
                require(stack.mysql(cid, ACTIVE_SQL) == '1')
                if action == 'schema':
                    require(stack.mysql(cid, SCHEMA_SQL) == '5:4:2')
                elif action == 'app-start':
                    stack.compose('up', '-d', '--no-build', '--no-recreate', '--wait', '--wait-timeout', '600', timeout=630)
        print(f'qa attachment db: {stage}=ok')
        return 0
    except (ContractError, OSError, ValueError, TypeError, AttributeError, KeyError, RuntimeError, subprocess.SubprocessError):
        print(f'qa attachment db: {stage}=failed', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
