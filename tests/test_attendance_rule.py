"""阶段 3 考勤规则：把 plan.md §2 / §6.3 与用户拍板的口径钉在源码上。

这些断言不是「实现细节检查」，而是防止口径被悄悄改掉：恰好 30 小时不算达标、
整周请假不参与判定、缺签退计 0 且记异常、跨日加班按日期分界切分、
结算只写绝对值（不做 total = total + delta）。真正的数值验证由
`foray-module-attendance` 的 JUnit 用例完成，这里锁住的是「规则还在不在」。
"""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ATTENDANCE_ROOT = ROOT / "foray-module-attendance/src/main/java/cn/foray/oa/module/attendance"
BUSINESS = ATTENDANCE_ROOT / "business"
CALCULATOR = BUSINESS / "ForayAttendanceCalculator.java"
DAY_ROW = BUSINESS / "ForayAttendanceDayRow.java"
WEEK_SUMMARY = BUSINESS / "ForayAttendanceWeekSummary.java"
PUNCH_ROW = BUSINESS / "ForayAttendancePunchRow.java"
DUTY_MODE = BUSINESS / "ForayAttendanceDutyModeEnum.java"
JUNIT = ROOT / "foray-module-attendance/src/test/java/cn/foray/oa/module/attendance/business/ForayAttendanceCalculatorTest.java"


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件：{path}"
    return path.read_text(encoding="utf-8")


def test_calculator_is_pure_function_without_io():
    source = read(CALCULATOR)
    assert "public final class ForayAttendanceCalculator" in source
    assert "private ForayAttendanceCalculator()" in source
    # 纯函数不碰数据库、不读系统时钟、不依赖 Spring
    for forbidden in ("import java.time.Clock", "LocalDateTime.now(", "LocalDate.now(",
                      "jdbc", "Mapper", "@Component", "@Service", "Autowired"):
        assert forbidden not in source, f"纯函数里不该出现 {forbidden}"
    assert 'ZONE_ID = "Asia/Shanghai"' in source
    assert 'THRESHOLD_HOURS = new BigDecimal("30")' in source
    assert "HOURS_DIGITS = 4" in source
    assert "WEEK_DAYS = 7" in source


def test_calc_week_signature_matches_plan():
    source = read(CALCULATOR)
    assert "public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches," in source
    assert "List<LocalDate> leaveDays," in source
    assert "LocalDate weekStart," in source
    # plan.md §6.3 的形态：hours[] + leaveDays[] + weekStart -> WeekSummary
    assert "public static ForayAttendanceWeekSummary calcWeek(List<ForayAttendancePunchRow> punches,\n" in source
    assert "ForayAttendanceWeekSummary dayHours" not in source
    summary = read(WEEK_SUMMARY)
    assert "List<BigDecimal> dayHours" in summary
    assert "public BigDecimal weekHours()" in summary


def test_threshold_is_strictly_greater_than_thirty_hours():
    source = read(CALCULATOR)
    assert "boolean ok = onLeave || total.compareTo(THRESHOLD_HOURS) > 0;" in source, \
        "达标判定必须是严格大于 30 小时，恰好 30 不算"


def test_full_week_leave_skips_threshold():
    source = read(CALCULATOR)
    assert "boolean onLeave = leave.size() >= WEEK_DAYS;" in source
    assert "onLeave || total.compareTo(THRESHOLD_HOURS) > 0" in source


def test_missing_checkout_counts_zero_and_anomaly():
    day_row = read(DAY_ROW)
    assert "public boolean isAbnormal()" in day_row
    assert "return openSessions > 0;" in day_row
    calculator = read(CALCULATOR)
    # 未闭合的会话不产生时长
    assert "if (punch == null || !punch.isClosed())" in calculator
    assert "if (!to.isAfter(from))" in calculator


def test_overnight_session_split_by_calendar_day():
    source = read(CALCULATOR)
    assert "public static Map<LocalDate, Long> splitByDay(ForayAttendancePunchRow punch)" in source
    assert "LocalDateTime dayEnd = day.plusDays(1).atStartOfDay();" in source
    assert "result.merge(day, seconds, Long::sum);" in source


def test_week_start_is_monday_in_shanghai():
    source = read(CALCULATOR)
    assert "public static LocalDate weekStartOf(LocalDate day)" in source
    assert "return day.minusDays(day.getDayOfWeek().getValue() - 1L);" in source


def test_duty_supports_date_and_weekday_registration():
    source = read(DUTY_MODE)
    assert "DATE(1, \"按日期\")" in source
    assert "WEEKDAY(2, \"按星期\")" in source
    assert "public boolean covers(" in source
    assert "public static List<Long> preferDateRows(" in source, "旧口径：按日期的行优先"
    assert "public static Integer parseWeekday(String text)" in source
    for legacy in ('case "周一": case "一": case "星期一": case "mon": case "monday": case "1":',
                   'case "周日": case "周天": case "星期日": case "星期天": case "日": case "天":',
                   'case "七": case "周七": case "sun": case "sunday": case "7":',
                   'case "周六": case "六": case "星期六":'):
        assert legacy in source, f"旧写法兼容缺失：{legacy}"


def test_punch_row_requires_check_in():
    source = read(PUNCH_ROW)
    assert "public record ForayAttendancePunchRow(LocalDateTime checkInAt, LocalDateTime checkOutAt)" in source
    assert 'throw new IllegalArgumentException("签到时刻不能为空");' in source
    assert "public boolean isClosed()" in source


def test_junit_covers_required_branches():
    source = read(JUNIT)
    for case in ("恰好 30 小时不达标", "整周请不参与达标判定", "缺签退计 0", "跨日加班按日期分界切分到两天",
                 "按日期优先", "周初快照"):
        assert case in source, f"缺少用例：{case}"
    assert "assertFalse(exact.ok(), \"恰好 30 小时不算达标\");" in source
    assert "new BigDecimal(\"3.0000\")" in source and "new BigDecimal(\"5.0000\")" in source


def test_module_has_junit_test_dependency():
    pom = read(ROOT / "foray-module-attendance/pom.xml")
    assert "<artifactId>junit-jupiter</artifactId>" in pom
    assert "<scope>test</scope>" in pom
    assert "<artifactId>lombok</artifactId>" in pom