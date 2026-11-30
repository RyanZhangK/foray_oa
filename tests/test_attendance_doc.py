"""阶段 3 收口文档的契约测试：docs/stage3-attendance.md 与 plan.md 进度表。

阶段 3 的规则里有几条是「用户拍过板、以后不能悄悄改」的口径——恰好 30h 不达标、
整周请假不参与判定、缺签退计 0 不补时长、周结算绝对值写入且幂等。这些口径一旦被
代码改掉而文档没跟上，后来的人就会照着错的文档改；所以这里把文档、建表脚本、
纯函数三处一起钉住。
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "stage3-attendance.md"
PLAN = ROOT / "plan.md"
SQL = ROOT / "sql" / "foray-attendance-schema.sql"
CALC = ROOT / "foray-module-attendance" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "module" / "attendance" / "business" / "ForayAttendanceCalculator.java"
PUNCH_DO = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "dal" / "dataobject" / "attendance" / "ForayAttendancePunchDO.java"
SERVICE_IMPL = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "attendance" / "ForayAttendanceServiceImpl.java"
SETTLE_JOB = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "job" / "ForayAttendanceSettleJob.java"
JOB_SERVICE = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server" / "service" / "job" / "ForayAttendanceSettleJobService.java"

# 文档不得出现的真实凭据形态（与其它文档测试同一口径）
SECRET_PATTERNS = [
    r"cli_[0-9a-zA-Z]{12,}",
    r"app_secret\s*[:=]\s*[0-9a-zA-Z]{8,}",
    r"ou_[0-9a-f]{20,}",
    r"Bearer\s+[A-Za-z0-9._-]{16,}",
]


def _text(path):
    return path.read_text(encoding="utf-8")


def test_doc_exists_and_has_all_sections():
    text = _text(DOC)
    for n in range(1, 11):
        assert f"## {n}." in text, f"缺少第 {n} 节"


def test_doc_records_five_tables():
    text = _text(DOC)
    for table in (
        "foray_attendance_punch",
        "foray_attendance_week",
        "foray_attendance_leave",
        "foray_attendance_duty",
        "foray_attendance_duty_person",
    ):
        assert table in text, f"文档没有提到 {table}"


def test_doc_records_threshold_and_week_boundary():
    text = _text(DOC)
    assert "30" in text
    assert "Asia/Shanghai" in text
    assert "周一" in text
    # 恰好 30h 不达标这条是用户拍板的口径，推导不出，必须显式写
    assert "恰好 30h 不达标" in text
    assert "整周请假" in text


def test_doc_records_idempotency_and_snapshot():
    text = _text(DOC)
    assert "绝对值" in text
    assert "幂等" in text
    assert "(user_id, week_start)" in text
    assert "周初时长" in text


def test_doc_records_three_seed_pitfalls():
    text = _text(DOC)
    assert "assignRoleMenu" in text
    assert "withTenantIgnore" in text
    assert "全量覆盖" in text


def test_doc_lists_api_permissions():
    text = _text(DOC)
    for perm in (
        "foray:attendance:punch",
        "foray:attendance:query",
        "foray:attendance:leave",
        "foray:attendance:team",
        "foray:duty:query",
        "foray:duty:write",
    ):
        assert perm in text, f"文档缺少权限码 {perm}"


def test_doc_records_real_receipts():
    text = _text(DOC)
    for rid in ("1100006001", "1100006002", "1100009001", "1100006005", "1100006010", "1100006009", "1100006011"):
        assert rid in text, f"文档缺少实测错误码 {rid}"
    assert "hours=19.0000" in text


def test_doc_has_known_gaps():
    text = _text(DOC)
    assert "已知缺口" in text
    assert "回放" in text


def test_doc_has_no_secrets():
    text = _text(DOC)
    for pattern in SECRET_PATTERNS:
        assert not re.search(pattern, text), f"文档里出现了疑似凭据：{pattern}"


def test_plan_progress_row_marks_stage3_done():
    text = _text(PLAN)
    # 进度表两处都有「3 考勤」行：阶段表与 §5.1 交付进度。取 §5.1 那张
    progress = text.split("### 5.1 交付进度")[1]
    match = re.search(r"^\| 3 考勤 \| (.+?) \| (.+?) \|", progress, re.MULTILINE)
    assert match, "plan.md §5.1 进度表里找不到「3 考勤」行"
    status, record = match.group(1), match.group(2)
    assert status.strip() == "已完成", f"3 考勤 状态是 {status}"
    assert "docs/stage3-attendance.md" in record


def test_doc_matches_sql_unique_key():
    sql = _text(SQL)
    doc = _text(DOC)
    assert "uk_foray_attendance_week_user_start" in sql
    assert "uk_foray_attendance_week_user_start" in doc


def test_doc_matches_calculator_threshold():
    code = _text(CALC)
    doc = _text(DOC)
    assert 'THRESHOLD_HOURS = new BigDecimal("30")' in code
    assert "THRESHOLD_HOURS" in doc
    assert "HOURS_DIGITS" in doc


def test_punch_table_does_not_store_duration():
    sql = _text(SQL)
    # 只取 foray_attendance_punch 的建表片段：从它的 CREATE TABLE 起，到下一个
    # CREATE TABLE（也就是 week 表）为止
    start = sql.index("CREATE TABLE IF NOT EXISTS foray_attendance_punch")
    end = sql.index("CREATE TABLE IF NOT EXISTS foray_attendance_week")
    punch_block = sql[start:end]
    assert "check_in_at" in punch_block
    assert "check_out_at" in punch_block
    # 列名才判违规；注释里解释「时长是算出来的」不算
    assert not re.search(r"^\s+`?hours`?\s", punch_block, re.MULTILINE), "打卡表不应该存时长列"
    assert "时长是算出来的" in _text(DOC)


def test_settle_job_uses_weekly_cron_and_tenant_context():
    code = _text(SETTLE_JOB)
    assert 'zone = ForayAttendanceCalculator.ZONE_ID' in code or "ZONE_ID" in code
    assert "MON" in code
    assert "TenantContextHolder" in code


def test_service_writes_absolute_hours_and_guards_punch():
    code = _text(SERVICE_IMPL)
    assert "setHours(summary.totalHours())" in code
    assert "ATTENDANCE_ALREADY_CHECKED_IN" in code
    assert "ATTENDANCE_NOT_CHECKED_IN" in code


def test_settle_service_guards_unfinished_week():
    code = _text(JOB_SERVICE)
    assert "ATTENDANCE_SETTLE_WEEK_NOT_FINISHED" in code
    assert "isAllGroups" in code


def test_punch_do_stores_timestamps_not_duration():
    code = _text(PUNCH_DO)
    assert "checkInAt" in code
    assert "checkOutAt" in code
    assert "hours" not in code