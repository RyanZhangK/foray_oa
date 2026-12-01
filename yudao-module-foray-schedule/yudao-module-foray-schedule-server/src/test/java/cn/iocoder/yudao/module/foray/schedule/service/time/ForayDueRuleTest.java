package cn.iocoder.yudao.module.foray.schedule.service.time;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ForayDueRule} 单测 —— 移植自旧仓库 d419f79 的 {@code ForayDueRuleTest}，
 * 并补齐「提醒外挂」新增的 {@code reminderTriggerTime}。
 *
 * <p>它的价值不在覆盖率，而在于把「纯日期截止 = 次日 00:00」这条口头约定钉成断言：
 * 改实现的人只要不动这些用例，就不会把「8 月 31 日整天的任务」算成 8 月 30 日就逾期。
 *
 * @author foray
 */
class ForayDueRuleTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static LocalDateTime at(int month, int day, int hour, int minute) {
        return LocalDateTime.of(2026, month, day, hour, minute);
    }

    private static long millis(LocalDateTime time) {
        return time.atZone(ZONE).toInstant().toEpochMilli();
    }

    // ==================== dueBoundary ====================

    @Nested
    @DisplayName("截止边界 dueBoundary")
    class DueBoundaryTest {

        @Test
        @DisplayName("纯日期：边界取次日 00:00（当天整天都算未到期）")
        void dateOnly_boundaryIsNextDayStart() {
            Long boundary = ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), null,
                    ForayTimePrecisionEnum.DATE_ONLY);
            assertEquals(millis(at(9, 1, 0, 0)), boundary);
        }

        @Test
        @DisplayName("纯日期：跨月 / 跨年都按日历推进，不是简单 +24 小时")
        void dateOnly_crossesMonthAndYear() {
            assertEquals(millis(LocalDateTime.of(2027, 1, 1, 0, 0)),
                    ForayDueRule.dueBoundary(LocalDate.of(2026, 12, 31), null, ForayTimePrecisionEnum.DATE_ONLY));
            assertEquals(millis(LocalDateTime.of(2028, 3, 1, 0, 0)),
                    ForayDueRule.dueBoundary(LocalDate.of(2028, 2, 29), null, ForayTimePrecisionEnum.DATE_ONLY));
        }

        @Test
        @DisplayName("纯日期：即使残留了时刻，也必须被忽略（切换精度不清值的老 bug）")
        void dateOnly_ignoresResidualTime() {
            Long boundary = ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), at(8, 31, 9, 30),
                    ForayTimePrecisionEnum.DATE_ONLY);
            assertEquals(millis(at(9, 1, 0, 0)), boundary);
        }

        @Test
        @DisplayName("精确时刻：边界就是时刻本身（同一分钟不算逾期）")
        void exactTime_boundaryIsTheInstant() {
            Long boundary = ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), at(8, 31, 18, 0),
                    ForayTimePrecisionEnum.EXACT_TIME);
            assertEquals(millis(at(8, 31, 18, 0)), boundary);
        }

        @Test
        @DisplayName("精确时刻但没给时刻：退化为纯日期语义，绝不抛异常")
        void exactTimeWithoutTime_fallsBackToDateOnly() {
            Long boundary = ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), null,
                    ForayTimePrecisionEnum.EXACT_TIME);
            assertEquals(millis(at(9, 1, 0, 0)), boundary);
        }

        @Test
        @DisplayName("精度为空：按默认精度（精确时刻）处理")
        void nullPrecision_usesDefault() {
            assertEquals(ForayTimePrecisionEnum.DEFAULT, ForayTimePrecisionEnum.of(null));
            assertEquals(millis(at(8, 31, 18, 0)),
                    ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), at(8, 31, 18, 0), null));
        }

        @Test
        @DisplayName("日期与时刻都为空：没有截止概念，返回 null 而不是 0")
        void nothingGiven_returnsNull() {
            assertNull(ForayDueRule.dueBoundary(null, null, ForayTimePrecisionEnum.DATE_ONLY));
            assertNull(ForayDueRule.dueBoundary(null, null, null));
        }

        @Test
        @DisplayName("时区固定为 Asia/Shanghai：机器时区不同也不能改变边界毫秒数")
        void timezoneIsFixed() {
            Long expected = LocalDateTime.of(2026, 9, 1, 0, 0).atZone(ZONE).toInstant().toEpochMilli();
            assertEquals(expected, ForayDueRule.dueBoundary(LocalDate.of(2026, 8, 31), null,
                    ForayTimePrecisionEnum.DATE_ONLY));
            assertEquals(ZONE, ForayDueRule.ZONE);
        }

        @Test
        @DisplayName("Instant 重载与 LocalDateTime 重载结果一致")
        void instantOverloadIsConsistent() {
            Instant expected = Instant.ofEpochMilli(millis(at(9, 1, 0, 0)));
            assertEquals(expected, Instant.ofEpochMilli(ForayDueRule.dueBoundary(
                    LocalDate.of(2026, 8, 31), null, ForayTimePrecisionEnum.DATE_ONLY)));
        }
    }

    // ==================== reminderTriggerTime ====================

    @Nested
    @DisplayName("提醒触发时刻 reminderTriggerTime")
    class ReminderTriggerTimeTest {

        @Test
        @DisplayName("提前 0 分钟 = 边界本身")
        void zeroAdvance() {
            long boundary = millis(at(9, 1, 0, 0));
            assertEquals(boundary, ForayDueRule.reminderTriggerTime(boundary, 0));
        }

        @Test
        @DisplayName("提前 1 天 = 边界前 1440 分钟（可跨月）")
        void oneDayAdvance() {
            long boundary = millis(at(9, 1, 0, 0));
            assertEquals(millis(at(8, 31, 0, 0)), ForayDueRule.reminderTriggerTime(boundary, 24 * 60));
        }

        @Test
        @DisplayName("边界为空时没有触发时刻")
        void nullBoundary() {
            assertNull(ForayDueRule.reminderTriggerTime(null, 60));
        }

        @Test
        @DisplayName("负数提前量视为非法参数，不能悄悄变成「延后提醒」")
        void negativeAdvanceRejected() {
            assertThrows(IllegalArgumentException.class, () -> ForayDueRule.reminderTriggerTime(0L, -1));
        }
    }

    // ==================== isOverdue / isDueSoon ====================

    @Nested
    @DisplayName("逾期与临期判定")
    class OverdueAndSoonTest {

        private final long boundary = millis(at(9, 1, 0, 0));

        @Test
        @DisplayName("到点即逾期（now >= boundary），边界是闭区间")
        void overdueAtBoundary() {
            int normal = ForayScheduleStatusEnum.NORMAL.getValue();
            assertTrue(ForayDueRule.isOverdue(normal, boundary, boundary));
            assertTrue(ForayDueRule.isOverdue(normal, boundary, boundary + 1));
            assertFalse(ForayDueRule.isOverdue(normal, boundary, boundary - 1));
        }

        @Test
        @DisplayName("已取消的日程永不逾期")
        void cancelledNeverOverdue() {
            assertFalse(ForayDueRule.isOverdue(ForayScheduleStatusEnum.CANCELLED.getValue(),
                    boundary, boundary + 86_400_000L));
        }

        @Test
        @DisplayName("临期窗口 72 小时，同样是闭区间")
        void dueSoonWindow() {
            int normal = ForayScheduleStatusEnum.NORMAL.getValue();
            long hours72 = 72L * 3600 * 1000;
            assertTrue(ForayDueRule.isDueSoon(normal, boundary, boundary - hours72));
            assertFalse(ForayDueRule.isDueSoon(normal, boundary, boundary - hours72 - 1));
            assertFalse(ForayDueRule.isDueSoon(normal, boundary, boundary + 1));
        }

        @Test
        @DisplayName("逾期与临期互斥：不允许同一条同时出现在两个列表里")
        void mutuallyExclusive() {
            int normal = ForayScheduleStatusEnum.NORMAL.getValue();
            long[] samples = {boundary - 200_000_000L, boundary - 1, boundary, boundary + 1};
            for (long now : samples) {
                assertFalse(ForayDueRule.isOverdue(normal, boundary, now)
                        && ForayDueRule.isDueSoon(normal, boundary, now));
            }
        }

        @Test
        @DisplayName("状态为空 / 边界为空时不判定为逾期或临期")
        void nullSafe() {
            assertFalse(ForayDueRule.isOverdue(null, boundary, boundary + 1));
            assertFalse(ForayDueRule.isOverdue(ForayScheduleStatusEnum.NORMAL.getValue(), null, boundary));
            assertFalse(ForayDueRule.isDueSoon(null, boundary, boundary - 1000));
            assertFalse(ForayDueRule.isDueSoon(ForayScheduleStatusEnum.NORMAL.getValue(), null, boundary - 1000));
        }
    }

    // ==================== 状态枚举 ====================

    @Nested
    @DisplayName("状态枚举与派生展示状态")
    class StatusEnumTest {

        @Test
        @DisplayName("只有有效（1）参与逾期/临期判定")
        void effectiveStatuses() {
            assertTrue(ForayScheduleStatusEnum.isEffective(1));
            assertFalse(ForayScheduleStatusEnum.isEffective(2));
            assertFalse(ForayScheduleStatusEnum.isEffective(null));
        }

        @Test
        @DisplayName("派生状态：已取消 / 待进行 / 进行中 / 已结束 互斥且完备")
        void deriveDisplayStatus() {
            long start = millis(at(8, 31, 9, 0));
            long end = millis(at(8, 31, 10, 0));
            int normal = ForayScheduleStatusEnum.NORMAL.getValue();
            assertEquals(ForayScheduleStatusEnum.DISPLAY_CANCELLED,
                    ForayScheduleStatusEnum.derive(ForayScheduleStatusEnum.CANCELLED.getValue(),
                            start, end, start));
            assertEquals(ForayScheduleStatusEnum.DISPLAY_PENDING,
                    ForayScheduleStatusEnum.derive(normal, start, end, start - 1));
            assertEquals(ForayScheduleStatusEnum.DISPLAY_IN_PROGRESS,
                    ForayScheduleStatusEnum.derive(normal, start, end, start));
            assertEquals(ForayScheduleStatusEnum.DISPLAY_IN_PROGRESS,
                    ForayScheduleStatusEnum.derive(normal, start, end, end));
            assertEquals(ForayScheduleStatusEnum.DISPLAY_FINISHED,
                    ForayScheduleStatusEnum.derive(normal, start, end, end + 1));
        }

        @Test
        @DisplayName("派生状态缺时间时不抛异常（列表里已有脏数据也要能渲染）")
        void deriveNullSafe() {
            assertEquals(ForayScheduleStatusEnum.DISPLAY_PENDING,
                    ForayScheduleStatusEnum.derive(ForayScheduleStatusEnum.NORMAL.getValue(), null, null, 0L));
        }
    }

}