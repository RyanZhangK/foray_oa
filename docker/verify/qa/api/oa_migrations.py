"""Stage UP only before Compose starts; exercise rollback only on throwaway DBs."""
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
INIT = ROOT / 'docker/mysql/init'
UNITS = ('10', '11a')


def migration(unit, direction):
    path = ROOT / f'sql/mysql/oa-{unit}-{direction}.sql'
    if unit == '11a':
        path = ROOT / f'yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-{direction}.sql'
    text = path.read_text(encoding='utf8')
    text = re.sub(r'(?im)^\s*USE\s+`?foray_oa`?\s*;', '', text)
    if not text.strip() or re.search(r'(?im)^\s*USE\s|\b(?:DROP\s+DATABASE|TRUNCATE\s+TABLE)\b', text):
        raise ValueError(path.name)
    return text


def rehearse(history):
    from lib import sql, one, check
    db = f'foray_qa_oa_{os.getpid()}_{int(history)}'
    sql(f'CREATE DATABASE `{db}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci')
    try:
        for name in ('00-yudao-schema', '01-yudao-bpm-schema', 'foray_procurement', 'foray_attendance'):
            sql((INIT / (name + '.sql')).read_text().replace('USE foray_oa;', f'USE `{db}`;'), db)
        if history:
            sql("INSERT INTO system_notice(id,title,type,content,status,creator,tenant_id) VALUES (990001,'QA',1,'QA',0,'1',1)", db)
        for step, direction in enumerate(('up', 'up', 'down', 'up')):
            for unit in (UNITS if direction == 'up' else reversed(UNITS)):
                sql(migration(unit, direction), db)
                count = one("SELECT COUNT(*) FROM system_notice WHERE id=990001 AND content='QA'", db)
                check(f'OA-{unit} history={history} step={step} {direction} preserve notice', count == str(int(history)), count)
                if history and direction == 'up':
                    check('legacy notice remains ordinary and unpinned', one('SELECT COUNT(*) FROM oa_notice_policy WHERE notice_id=990001', db) == '0')
    finally:
        sql(f'DROP DATABASE `{db}`')


if __name__ == '__main__':
    if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('PROJECT') not in {f"foray-{job}-{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}" for job in ('qa', 'verify')}:
        raise SystemExit('isolated Actions project required')
    if sys.argv[1:] == ['stage']:
        for unit in UNITS:
            with (INIT / f'zz-qa-{unit}.sql').open('x') as out:
                out.write('USE foray_oa;\n' + migration(unit, 'up'))
    else:
        from lib import save_results
        rehearse(False)
        rehearse(True)
        sys.exit(bool(save_results('results_oa_migration.json')))
