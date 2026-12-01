package cn.iocoder.yudao.module.foray.attendance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Method;
import java.time.LocalDate;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceSettleJob;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 周结算 Job 的参数解析测试（H1）。
 *
 * <p>Job 参数是线上唯一能「只补算一个人」的入口，所以解析必须容错：
 * 写错参数降级为整租户上一周并在日志里 warn，绝不因为参数笔误就静默什么都不做。
 */
class ForayAttendanceSettleJobParamTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);

    @Test
    @DisplayName("handler 方法已改名为 settle，且注册名仍是 forayAttendanceSettleJob")
    void handlerMethodIsSettleWithSameJobName() throws Exception {
        Method method = ForayAttendanceSettleJob.class.getMethod("settle", String.class);
        XxlJob annotation = method.getAnnotation(XxlJob.class);
        assertEquals(ForayAttendanceSettleJob.HANDLER_NAME, annotation.value());
        assertEquals("forayAttendanceSettleJob", annotation.value());
    }

    @Test
    @DisplayName("空参数：整租户上一自然周，无指定用户")
    void blankParamMeansLastWeekWholeTenant() {
        ForayAttendanceSettleJob.SettleParam param = ForayAttendanceSettleJob.parseParam(null);
        assertNull(param.userId());
        assertEquals(ForayAttendanceCalculator.lastWeekStart(
                LocalDate.now(ForayAttendanceCalculator.ZONE)), param.weekStart());
        assertEquals(param.weekStart(), ForayAttendanceSettleJob.parseParam("   ").weekStart());
    }

    @Test
    @DisplayName("只给日期：归一到周一，仍为整租户")
    void dateOnlyNormalisesToMonday() {
        ForayAttendanceSettleJob.SettleParam param = ForayAttendanceSettleJob.parseParam("2026-12-03");
        assertEquals(MONDAY, param.weekStart());
        assertNull(param.userId());
    }

    @Test
    @DisplayName("日期 + 用户：只结算该用户")
    void dateAndUserIdTargetsSingleUser() {
        ForayAttendanceSettleJob.SettleParam param = ForayAttendanceSettleJob.parseParam("2026-12-01,1024");
        assertEquals(MONDAY, param.weekStart());
        assertEquals(1024L, param.userId());
    }

    @Test
    @DisplayName("解析失败：降级为整租户上一周，而不是抛异常让调度中心记失败")
    void malformedParamFallsBackToLastWeek() {
        LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(
                LocalDate.now(ForayAttendanceCalculator.ZONE));
        assertEquals(lastWeek, ForayAttendanceSettleJob.parseParam("not-a-date").weekStart());
        assertNull(ForayAttendanceSettleJob.parseParam("not-a-date").userId());
        assertEquals(lastWeek, ForayAttendanceSettleJob.parseParam("2026-12-01,abc").weekStart());
        assertNull(ForayAttendanceSettleJob.parseParam("2026-12-01,abc").userId());
    }

}