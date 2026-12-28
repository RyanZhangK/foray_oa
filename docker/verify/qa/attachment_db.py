#!/usr/bin/env python3
"""Hosted QA-only attachment store setup and read-only proof. Never print SQL or raw Docker/MySQL output."""
import hashlib
import json
import os
from pathlib import Path
import re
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
        for key, value in (self.fixed | {'FORAY_API_URL': ORIGIN, 'FORAY_UI_URL': UI_ORIGIN,
                                         'QA_DB_HOST': '127.0.0.1', 'FORAY_DB_HOST': 'mysql'}).items():
            require(key not in e or e[key] == value)
        require(not any(k.startswith(('COMPOSE_', 'DOCKER_')) and k not in self.fixed for k in e)
                and not any(k in e for k in ('FORAY_PLATFORM_SQL_URL', 'FORAY_PLATFORM_SQL_SHA256', 'FORAY_XXL_JOB_ACCESS_TOKEN'))
                and canonical(ROOT / 'docker/mysql/init/00-yudao-schema.sql'))
        self.secret_lengths = {'FORAY_DB_PASSWORD': 48, 'MYSQL_ROOT_PASSWORD': 48,
                               'FORAY_REDIS_PASSWORD': 48, 'FORAY_ENCRYPTOR_PASSWORD': 32,
                               'DRILL_ADMIN_PASSWORD': 12}
        # Bypass ambient contexts and Compose interpolation. Do not pass credentials in argv/env to Docker.
        self.docker_env = {k: e[k] for k in ('PATH', 'HOME') if k in e}

    def docker(self, *args, sql=None, timeout=30):
        p = subprocess.run(['docker', '--host', 'unix:///var/run/docker.sock', *args],
                           input=sql, text=True, capture_output=True, cwd=ROOT, env=self.docker_env, timeout=timeout)
        require(p.returncode == 0)
        return p.stdout.strip()

    def compose(self, *args, timeout=30):
        return self.docker('compose', '-p', self.project, '--env-file', str(self.env_file),
                           '-f', str(self.compose_file), *args, timeout=timeout)

    def env_digest(self):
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
        return hashlib.sha256(data).hexdigest()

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

    def owned(self):
        record = json.loads(private_file(self.owner))
        require(record == self.inventory())
        return record['services']['mysql']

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
ACTIVE = f"""COALESCE({TABLES_VALID} AND {MASTER_COUNT}
  AND SUM(CASE WHEN deleted=b'0' AND storage=1 THEN 1 ELSE 0 END)=1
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
UPDATE infra_file_config SET master=b'0' WHERE @qa_valid=1 AND id=22;
UPDATE infra_file_config SET master=b'1', config=JSON_OBJECT('@class','{DB_CLASS}','domain','{ORIGIN}')
  WHERE @qa_valid=1 AND id=4;
COMMIT;
SELECT @qa_valid;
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


def verified_stack():
    stack = Stack()
    cid = stack.owned()
    stack.assert_health(cid)
    require(stack.mysql(cid, ACTIVE_SQL) == '1')
    return stack, cid


def active_master():
    try:
        verified_stack()
        return True
    except (ContractError, OSError, ValueError, RuntimeError, subprocess.SubprocessError):
        return False


def main():
    stage = 'identity'
    try:
        require(len(sys.argv) == 2 and sys.argv[1] in {'preflight', 'create', 'mysql-start', 'app-start', 'pin', 'active', 'proof', 'schema', 'status', 'stop'})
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
        else:
            cid = stack.owned()
            if action == 'mysql-start':
                stack.compose('up', '-d', '--no-build', '--no-recreate', '--wait', '--wait-timeout', '600', 'mysql', timeout=630)
            else:
                stack.assert_health(cid, before_java=action in {'pin', 'app-start'})
                if action == 'pin':
                    require(stack.mysql(cid, PIN_SQL) == '1')
                require(stack.mysql(cid, ACTIVE_SQL) == '1')
                if action == 'proof':
                    args = sys.stdin.read(64).split()
                    require(len(args) == 3)
                    require(stack.mysql(cid, proof_sql(*args)) == '1')
                elif action == 'schema':
                    require(stack.mysql(cid, SCHEMA_SQL) == '5:4:2')
                elif action == 'app-start':
                    stack.compose('up', '-d', '--no-build', '--no-recreate', '--wait', '--wait-timeout', '600', timeout=630)
        print(f'qa attachment db: {stage}=ok')
        return 0
    except (ContractError, OSError, ValueError, RuntimeError, subprocess.SubprocessError):
        print(f'qa attachment db: {stage}=failed', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
