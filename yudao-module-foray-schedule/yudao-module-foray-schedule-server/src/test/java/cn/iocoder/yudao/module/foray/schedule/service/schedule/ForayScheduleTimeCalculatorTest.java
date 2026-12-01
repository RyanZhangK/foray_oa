package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 时间计算单测：把「纯日期截止取次日 00:00」「切换精度清除残留时间值」两条铁律钉在断言里。
 *
 * @author foray
 */
class ForayScheduleTimeCalculatorTest {

    private static final int POINT = ForayScheduleTypeEnum.POINT.getType();
    private static final int PERIOD = ForayScheduleTypeEnum.PERIOD.getType();
    private static final int DATE_ONLY = ForayTimePrecisionEnum.DATE_ONLY.getValue();
    private static final int EXACT_TIME = ForayTimePrecisionEnum.EXACT_TIME.getValue();

    private static LocalDate day(int month, int d) {
        return LocalDate.of(2026, month, d);
    }

    private static LocalDateTime at(int month, int d, int hour, int minute) {
        return LocalDateTime.of(2026, month, d, hour, minute);
    }

    @Nested
    @DisplayName("时间点 POINT")
    class PointTest {

        @Test
        @DisplayName("精确时刻：结束 = 开始，不被拉长")
        void exactPointCollapsesEnd() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    POINT, EXACT_TIME, day(3, 1), at(3, 1, 9, 30), day(3, 5), at(3, 5, 18, 0), false);
            assertEquals(at(3, 1, 9, 30), time.start());
            assertEquals(at(3, 1, 9, 30), time.end());
            assertFalse(time.allDay());
        }

        @Test
        @DisplayName("纯日期点：落在当日 00:00，且推断为全天")
        void dateOnlyPoint() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    POINT, DATE_ONLY, day(3, 1), null, null, null, null);
            assertEquals(at(3, 1, 0, 0), time.start());
            assertEquals(at(3, 1, 0, 0), time.end());
            assertTrue(time.allDay());
        }

        @Test
        @DisplayName("点日程的截止边界：纯日期仍是次日 00:00")
        void pointDueBoundary() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    POINT, DATE_ONLY, day(3, 1), null, null, null, null);
            assertEquals(at(3, 2, 0, 0), time.dueBoundary());
        }

        @Test
        @DisplayName("end 必须等于 start（供写库前自检）")
        void validatePointInstant() {
            ForayScheduleTimeCalculator.validatePointInstant(at(3, 1, 9, 0), at(3, 1, 9, 0));
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> ForayScheduleTimeCalculator.validatePointInstant(at(3, 1, 9, 0), at(3, 1, 10, 0)));
            assertEquals(ErrorCodeConstants.SCHEDULE_POINT_MUST_BE_INSTANT.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("时间段 PERIOD")
    class PeriodTest {

        @Test
        @DisplayName("纯日期跨天：00:00 → 结束日 23:59")
        void dateOnlyPeriod() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 1), null, day(3, 3), null, null);
            assertEquals(at(3, 1, 0, 0), time.start());
            assertEquals(at(3, 3, 23, 59), time.end());
            assertTrue(time.allDay());
        }

        @Test
        @DisplayName("纯日期单日：同一天也必须是段（00:00 → 23:59），不能塌成点")
        void dateOnlySingleDay() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 1), null, day(3, 1), null, null);
            assertEquals(at(3, 1, 0, 0), time.start());
            assertEquals(at(3, 1, 23, 59), time.end());
            assertTrue(time.end().isAfter(time.start()));
        }

        @Test
        @DisplayName("精确时刻跨午夜的段：23:00 → 次日 01:00 按跨天处理而不是报错")
        void exactPeriodAcrossMidnight() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, EXACT_TIME, day(3, 1), at(3, 1, 23, 0), day(3, 1), at(3, 1, 1, 0), false);
            assertEquals(at(3, 1, 23, 0), time.start());
            assertEquals(at(3, 2, 1, 0), time.end());
        }

        @Test
        @DisplayName("结束日早于开始日：直接报错，不做'猜意图'的跨天修正")
        void endBeforeStartRejected() {
            ServiceException ex = assertThrows(ServiceException.class, () -> ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 5), null, day(3, 1), null, null));
            assertEquals(ErrorCodeConstants.SCHEDULE_PERIOD_END_AFTER_START.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("时间段缺结束：报「结束时间必填」，不默认等于开始日")
        void periodWithoutEndRejected() {
            ServiceException ex = assertThrows(ServiceException.class, () -> ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 1), null, null, null, null));
            assertEquals(ErrorCodeConstants.SCHEDULE_PERIOD_END_REQUIRED.getCode(), ex.getCode());
        }
    }

    @Nested
    @DisplayName("精度切换")
    class PrecisionSwitchTest {

        @Test
        @DisplayName("精确时刻 → 纯日期：残留的 18:00 必须被清掉，落成 00:00")
        void exactToDateOnlyClearsResidualTime() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 1), at(3, 1, 18, 0), day(3, 2), at(3, 2, 19, 30), true);
            assertEquals(at(3, 1, 0, 0), time.start(),
                    "切到纯日期后，开始时刻残留值必须清零");
            assertEquals(at(3, 2, 23, 59), time.end(),
                    "切到纯日期后，结束时刻残留值必须清零");
            assertEquals(ForayTimePrecisionEnum.DATE_ONLY, time.precision());
        }

        @Test
        @DisplayName("纯日期 → 精确时刻：时刻沿用用户新填的值，日期不被时刻覆盖")
        void dateOnlyToExactUsesNewTime() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, EXACT_TIME, day(3, 1), at(3, 1, 8, 0), day(3, 1), at(3, 1, 12, 0), false);
            assertEquals(at(3, 1, 8, 0), time.start());
            assertEquals(at(3, 1, 12, 0), time.end());
            assertEquals(ForayTimePrecisionEnum.EXACT_TIME, time.precision());
        }

        @Test
        @DisplayName("时刻与日期不同日：按给定日期归位，不静默换成时刻自带的日期")
        void timeDateMismatchUsesGivenDate() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    POINT, EXACT_TIME, day(3, 5), at(3, 1, 9, 0), null, null, false);
            assertEquals(at(3, 5, 9, 0), time.start());
        }

        @Test
        @DisplayName("纯日期段的截止边界仍是结束日次日 00:00")
        void dateOnlyPeriodBoundary() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, DATE_ONLY, day(3, 1), null, day(3, 3), null, null);
            assertEquals(at(3, 4, 0, 0), time.dueBoundary());
            assertEquals(ForayScheduleTimeHelper.toEpochMilli(at(3, 4, 0, 0)), time.dueBoundaryMillis());
        }

        @Test
        @DisplayName("精确时刻段的截止边界就是结束时刻")
        void exactPeriodBoundary() {
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    PERIOD, EXACT_TIME, day(3, 1), at(3, 1, 9, 0), day(3, 1), at(3, 1, 10, 30), false);
            assertEquals(at(3, 1, 10, 30), time.dueBoundary());
        }
    }

    @Nested
    @DisplayName("入参与角色校验")
    class ValidationTest {

        @Test
        @DisplayName("日期与时刻都空：报时间必填")
        void emptyTimeRejected() {
            ServiceException ex = assertThrows(ServiceException.class, () -> ForayScheduleTimeCalculator.calculate(
                    POINT, EXACT_TIME, null, null, null, null, null));
            assertEquals(ErrorCodeConstants.SCHEDULE_TIME_REQUIRED.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("参与人角色只能是参与人 / 关注者，负责人走 ownerUserId 通道")
        void assignableRoles() {
            ForayScheduleTimeCalculator.validateAssignableRole(ForayParticipantRoleEnum.PARTICIPANT.getRole());
            ForayScheduleTimeCalculator.validateAssignableRole(ForayParticipantRoleEnum.WATCHER.getRole());
            assertThrows(ServiceException.class,
                    () -> ForayScheduleTimeCalculator.validateAssignableRole(ForayParticipantRoleEnum.OWNER.getRole()));
            assertThrows(ServiceException.class, () -> ForayScheduleTimeCalculator.validateAssignableRole(null));
            assertThrows(ServiceException.class,
                    () -> ForayScheduleTimeCalculator.validateAssignableRole(99));
        }
    }

}