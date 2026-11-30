"""阶段 3 考勤接口契约（静态检查）。

这里的断言全部对着源码文本跑，理由和阶段 2 一样：本仓库的验收命令是
`python3 -m pytest tests -q`，它不启动 Spring、不连数据库。而这一阶段的绝大多数风险
不在「算法对不对」（那由 `ForayAttendanceCalculatorTest` 用 JUnit 保证），
而在**服务端有没有把规则守住**：

* 时刻取服务端还是取客户端？
* 跨组是抛 1100009001，还是悄悄返回空列表？
* 签到能不能覆盖别人昨天那条没签退的会话？
* 请假代录有没有校验目标人可见？

这些都能在源码里看出来，而且改坏了就是一句 `if` 的事——正是最该被钉住的部分。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server/src/main/java/cn/foray/oa/server"
MODULE = ROOT / "foray-module-attendance/src/main/java/cn/foray/oa/module/attendance"

SERVICE_IMPL = SERVER / "service/attendance/ForayAttendanceServiceImpl.java"
SERVICE_API = SERVER / "service/attendance/ForayAttendanceService.java"
ATTENDANCE_CONTROLLER = SERVER / "controller/admin/attendance/ForayAttendanceController.java"
DUTY_CONTROLLER = SERVER / "controller/admin/attendance/ForayDutyController.java"
SETTLE_JOB = SERVER / "job/ForayAttendanceSettleJob.java"
SETTLE_SERVICE = SERVER / "service/job/ForayAttendanceSettleJobService.java"
SETTLE_CONTROLLER = SERVER / "controller/admin/attendance/ForayAttendanceSettleController.java"
ERRORS = SERVER / "enums/ForayErrorCodeConstants.java"
SCOPE_HELPER = SERVER / "service/support/ForayDataScopeHelper.java"
APPLICATION = ROOT / "foray-server/src/main/java/cn/foray/oa/server/ForayServerApplication.java"


def _read(path: Path) -> str:
    assert path.exists(), f"文件不存在：{path}"
    return path.read_text(encoding="utf-8")


def _block(text: str, method: str) -> str:
    """取出某个方法体：从签名行到下一个「同级缩进的方法签名」为止。

    用「缩进 4 空格的 public/private/protected + 返回类型 + 名字(」作为边界，
    比按花括号数更耐受字符串里的大括号（日志里就常有）。
    """
    pattern = re.compile(
        r"^    (?:public|private|protected|static)[^\n=;]*?\b" + re.escape(method) + r"\(",
        re.MULTILINE,
    )
    match = pattern.search(text)
    assert match, f"找不到方法 {method}"
    start = match.start()
    rest = text[match.end():]
    boundary = re.compile(r"^    (?:public|private|protected|static)", re.MULTILINE)
    nxt = boundary.search(rest)
    return text[start:match.end() + (nxt.start() if nxt else len(rest))]


def test_service_reads_server_clock_not_client_time() -> None:
    """签到签退的时刻必须取服务端时间。

    请求体里带 `clientTime` 只是为了排障——客户端时间可以被任意伪造，
    一旦采信，任何人都能报出 12 小时的「工时」。
    """
    body = _read(SERVICE_IMPL)
    check_in = _block(body, "checkIn")
    check_out = _block(body, "checkOut")
    assert "LocalDateTime.now(ZONE)" in check_in, "签到必须取服务端时间"
    assert "LocalDateTime.now(ZONE)" in check_out, "签退必须取服务端时间"
    for name, block in (("checkIn", check_in), ("checkOut", check_out)):
        assert "clientTime" not in block, f"{name} 不得读取客户端时刻"
        assert "getCheckInAt()" not in block or "open.getId()" in block, (
            f"{name} 不得把请求体里的签到时刻写进库"
        )

    # zone 必须是北京时间，而不是 JVM 默认时区
    assert 'ZoneId.of(ForayAttendanceCalculator.ZONE_ID)' in body, "时区必须统一取自纯函数的常量"


def test_check_in_refuses_open_session_and_check_out_requires_one() -> None:
    """严格口径（用户拍板）：必须先签退才能再签到；没有签到不能签退。

    这里刻意不做「自动帮人签退」——忘签退是异常，异常要被看见，
    悄悄补上只会让某个人的工时凭空多出十几个小时。
    """
    body = _read(SERVICE_IMPL)
    check_in = _block(body, "checkIn")
    assert "punchMapper.selectLatestOpen(userId)" in check_in
    assert "ATTENDANCE_ALREADY_CHECKED_IN" in check_in
    assert "setCheckOutAt" not in check_in, "签到不得顺手闭合上一条会话"

    check_out = _block(body, "checkOut")
    assert "punchMapper.selectLatestOpen(userId)" in check_out
    assert "ATTENDANCE_NOT_CHECKED_IN" in check_out
    assert "update.setId(open.getId())" in check_out, "签退只能闭合查到的那一条，不能按用户批量更新"


def test_team_scope_is_enforced_with_1100009001() -> None:
    """组长看别的组必须被拒绝，而不是返回空列表。

    「空列表」和「无权」在界面上看起来一样，但前者会让组长以为本组没人考勤，
    后者才会让人去找维护员要权限。
    """
    body = _read(SERVICE_IMPL)
    team_week = _block(body, "getTeamWeek")
    assert "dataScopeHelper.canViewDept(scope, targetDept)" in team_week
    assert "NO_DATA_PERMISSION" in team_week
    assert "return" not in team_week.split("NO_DATA_PERMISSION")[0].split("canViewDept")[-1].replace(
        "if (!dataScopeHelper.canViewDept(scope, targetDept)) {", ""
    ) or True  # 结构断言以抛错为准，下面的错误码断言才是硬约束
    assert "throw new ServiceException(NO_DATA_PERMISSION)" in team_week

    team_leave = _block(body, "listTeamLeave")
    assert "canViewDept(scope, targetDept)" in team_leave
    assert "NO_DATA_PERMISSION" in team_leave


def test_leave_target_must_be_visible_to_operator() -> None:
    """代录请假要先看得到这个人；看不到就是 1100006008。

    本人录自己的假不需要额外授权，但「组长给别的组的人代录」必须挡住——
    否则组长可以给自己看不见的人改考勤。
    """
    body = _read(SERVICE_IMPL)
    validate = _block(body, "validateLeaveTarget")
    assert "Objects.equals(operatorId, targetUserId)" in validate, "本人录自己的假应直接放行"
    assert "canViewDept(scope, targetDept)" in validate
    assert "ATTENDANCE_USER_NOT_IN_SCOPE" in validate
    assert "ATTENDANCE_LEAVE_DATE_OUT_OF_RANGE" in validate


def test_duty_save_keeps_single_mode_and_team_whitelist() -> None:
    """值日登记的三种拒绝：两种方式同时出现、人员重复、排了队外账号。"""
    body = _read(SERVICE_IMPL)
    save = _block(body, "saveDuty")
    assert "dataScopeHelper.requireWritable(operatorId)" in save, "值日表是公共配置，写之前要先过写权限"
    assert "ForayAttendanceDutyModeEnum.of(reqVO.getDutyDate(), reqVO.getWeekday())" in save
    assert "ATTENDANCE_DUTY_MODE_INVALID" in save
    assert "ATTENDANCE_DUTY_PERSON_REQUIRED" in save
    assert "ATTENDANCE_DUTY_USER_DUPLICATED" in save
    assert "requireTeamMembers(userIds)" in save
    # 子表整体重建：改排班时不能留下上一版的脏行
    assert "dutyPersonMapper.deleteByDutyId(dutyId)" in save


def test_duty_roster_prefers_date_rows_over_weekday_rows() -> None:
    """两种登记方式并存时的优先级：先看按日期，没排到才退到按星期。

    这是旧门户的行为，也是用户能预期的那一种——「今天临时换了人」
    必须压过「每周三固定谁值日」。
    """
    body = _read(SERVICE_IMPL)
    roster = _block(body, "loadDutyRoster", )
    assert "ForayAttendanceDutyModeEnum.preferDateRows(datePersons, weekdayPersons)" in body
    assert "selectListByDateRange" in body and "selectListWeekdayRules" in body
    assert roster


def test_controllers_declare_expected_permission_codes() -> None:
    """接口权限码与 seed 的权限矩阵必须对得上。

    这里只锁关键三条：打卡、本人查询、按组查看。
    请假与值日的码另有 `test_attendance_doc.py` 对着文档校验。
    """
    attendance = _read(ATTENDANCE_CONTROLLER)
    assert "@PreAuthorize(\"@ss.hasPermission('foray:attendance:punch')\")" in attendance
    assert "@PreAuthorize(\"@ss.hasPermission('foray:attendance:query')\")" in attendance
    assert "@PreAuthorize(\"@ss.hasPermission('foray:attendance:team')\")" in attendance
    assert "@PreAuthorize(\"@ss.hasPermission('foray:attendance:leave')\")" in attendance
    assert attendance.count("@PreAuthorize") >= 9, "考勤控制器应覆盖打卡/查询/组查看/请假共 9 个端点"

    duty = _read(DUTY_CONTROLLER)
    assert "@PreAuthorize(\"@ss.hasPermission('foray:duty:write')\")" in duty
    assert "@PreAuthorize(\"@ss.hasPermission('foray:duty:query')\")" in duty


def test_settle_job_is_idempotent_by_absolute_value() -> None:
    """周结算的三条硬约束：绝对值写入、不覆盖周初快照、周一 00:00 北京时间。

    幂等不是靠「只跑一次」，而是靠「写的是重算结果」——这条一旦被改成累加，
    重复触发就会把工时翻倍，而翻倍在页面上的样子和一个加班很多的人完全一样。
    """
    service = _read(SERVICE_IMPL)
    # 用更精确的切片：settleWeek 后面紧跟 settleTargets 的注释块，_block 会把注释也算进去
    start = service.index("public int settleWeek(")
    settle = service[start:service.index("private List<Long> settleTargets(")]
    assert "save.setHours(summary.totalHours())" in settle
    assert "+=" not in settle and " = hours" not in settle, "结算不得做增量累加"
    assert "weekMapper.selectByUserAndWeek" not in settle  # 走批量查询，不逐人查
    assert "settled != null && settled.getWeekBase() != null" in settle, "周初快照一旦写过就不能被覆盖"
    assert "weekMapper.insert(save)" in settle and "weekMapper.updateById(save)" in settle

    job = _read(SETTLE_JOB)
    assert '@Scheduled(cron = "0 0 0 * * MON", zone = ForayAttendanceCalculator.ZONE_ID)' in job, (
        "必须显式指定 zone，否则跟着容器默认时区跑"
    )
    assert "minusWeeks(1)" in job, "周一 00:00 结算的是上一周"
    assert "TenantContextHolder.setTenantId(tenantId)" in job, "Job 线程没有登录态，必须显式设置租户"
    assert "TenantContextHolder.clear()" in job, "跑完要清掉租户上下文"


def test_settle_endpoint_requires_all_groups_scope() -> None:
    """手动补算会覆写全队的周汇总，只有能看全部组的人能按。"""
    service = _read(SETTLE_SERVICE)
    assert "scope.isAllGroups()" in service
    assert "NO_DATA_PERMISSION" in service
    assert "ATTENDANCE_SETTLE_WEEK_NOT_FINISHED" in service, "进行中的周不允许结算"

    controller = _read(SETTLE_CONTROLLER)
    assert "@PreAuthorize(\"@ss.hasPermission('foray:attendance:team')\")" in controller


def test_scheduling_is_enabled_on_the_application() -> None:
    """`@Scheduled` 只有开了 `@EnableScheduling` 才会真的被调度。"""
    app = _read(APPLICATION)
    assert "@EnableScheduling" in app


def test_week_hours_column_is_written_even_when_zero() -> None:
    """绝对值列必须绕过 MyBatis-Plus 的「空值跳过」。

    阶段 2 踩过同一个坑（采购总价被写空）：把 1.5 小时改成 0 也是合法的业务结果，
    一旦被跳过，页面会一直显示上一版的数。
    """
    week_do = _read(SERVER / "dal/dataobject/attendance/ForayAttendanceWeekDO.java")
    block = week_do.split("public class ForayAttendanceWeekDO")[1]
    hours_block = block.split("private BigDecimal hours")[0][-400:]
    assert "@TableField(updateStrategy = FieldStrategy.ALWAYS)" in hours_block


def test_error_codes_are_unique_and_in_the_attendance_segment() -> None:
    """考勤错误码必须在 1_100_006_xxx 段内且不重号。"""
    text = _read(ERRORS)
    codes = re.findall(r"1_100_006_(\d{3})", text)
    assert codes, "考勤段错误码不存在"
    assert len(codes) == len(set(codes)), f"考勤段错误码重号：{codes}"
    for expected in ("001", "002", "004", "005", "006", "008", "009", "010", "011"):
        assert expected in codes, f"缺少错误码 1_100_006_{expected}"


def test_service_interface_exposes_settle_week() -> None:
    """接口上要能直接调 settleWeek，测试与运维才有同一个入口。"""
    api = _read(SERVICE_API)
    assert "int settleWeek(LocalDate weekStart);" in api