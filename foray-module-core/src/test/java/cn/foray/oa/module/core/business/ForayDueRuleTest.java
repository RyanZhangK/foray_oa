package cn.foray.oa.module.core.business;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 72 小时临期规则与截止边界的边界值测试。
 *
 * <p>测试目标不是「方法能跑」，而是把旧门户 {@code compute.py} 的口径逐条钉住：
 * 精度口径、边界时刻、两种状态集合、边界值相等时的归属。
 */
@DisplayName("ForayDueRule - 截止边界与 72 小时临期")
class ForayDueRuleTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static long millis(LocalDateTime time) {
        return time.atZone(ZONE).toInstant().toEpochMilli();
    }

    @Test
    @DisplayName("纯日期精度：边界取截止日次日 00:00 Asia/Shanghai")
    void dateOnlyBoundaryIsNextMidnight() {
        LocalDate due = LocalDate.of(2026, 12, 1);
        Long boundary = ForayDueRule.dueBoundary(due, null, ForayTimePrecisionEnum.DATE_ONLY);
        assertEquals(millis(LocalDateTime.of(2026, 12, 2, 0, 0)), boundary,
                "纯日期的截止边界必须是次日零点，否则当天 00:00 就被判逾期，整体偏一天");
    }

    @Test
    @DisplayName("纯日期精度跨月：11 月 30 日 → 12 月 1 日 00:00")
    void dateOnlyBoundaryCrossesMonth() {
        Long boundary = ForayDueRule.dueBoundary(LocalDate.of(2026, 11, 30), null,
                ForayTimePrecisionEnum.DATE_ONLY);
        assertEquals(millis(LocalDateTime.of(2026, 12, 1, 0, 0)), boundary);
    }

    @Test
    @DisplayName("精确时刻精度：边界就是那个时刻本身，不做次日推算")
    void exactTimeBoundaryIsItself() {
        LocalDateTime due = LocalDateTime.of(2026, 12, 1, 18, 30, 15);
        Long boundary = ForayDueRule.dueBoundary(null, due, ForayTimePrecisionEnum.EXACT_TIME);
        assertEquals(millis(due), boundary);
    }

    @Test
    @DisplayName("精确时刻精度但只填了日期：退化成次日零点，而不是当天 00:00")
    void exactTimeWithoutTimeFallsBackToNextMidnight() {
        LocalDate due = LocalDate.of(2026, 12, 1);
        Long boundary = ForayDueRule.dueBoundary(due, null, ForayTimePrecisionEnum.EXACT_TIME);
        assertEquals(millis(LocalDateTime.of(2026, 12, 2, 0, 0)), boundary);
    }

    @Test
    @DisplayName("没有任何截止信息时边界为 null，不参与逾期与临期")
    void noDueInfoMeansNoBoundary() {
        assertNull(ForayDueRule.dueBoundary(null, null, ForayTimePrecisionEnum.DATE_ONLY));
        assertNull(ForayDueRule.dueBoundary(null, null, ForayTimePrecisionEnum.EXACT_TIME));
        assertFalse(ForayDueRule.isOverdue(0, null, 1_000_000L));
        assertFalse(ForayDueRule.isDueSoon(0, null, 1_000_000L));
    }

    @Test
    @DisplayName("逾期判定：now >= 边界即逾期（相等算逾期）")
    void overdueAtExactBoundary() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertFalse(ForayDueRule.isOverdue(0, boundary, boundary - 1));
        assertTrue(ForayDueRule.isOverdue(0, boundary, boundary), "边界相等算逾期，与旧门户一致");
        assertTrue(ForayDueRule.isOverdue(0, boundary, boundary + 1));
    }

    @Test
    @DisplayName("临期判定：72 小时整仍算临期，超过 1 毫秒就不算")
    void dueSoonExactlySeventyTwoHours() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        long seventyTwoHours = 72L * 3_600_000L;
        assertTrue(ForayDueRule.isDueSoon(0, boundary, boundary - seventyTwoHours),
                "恰好 72 小时应算临期（阈值是闭区间）");
        assertFalse(ForayDueRule.isDueSoon(0, boundary, boundary - seventyTwoHours - 1),
                "超过 72 小时 1 毫秒就不算临期");
    }

    @Test
    @DisplayName("逾期与临期互斥：同一时刻不可能既逾期又临期")
    void overdueAndDueSoonAreExclusive() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        for (long offset : new long[]{-100L * 3_600_000L, -72L * 3_600_000L, -1L, 0L, 1L, 72L * 3_600_000L}) {
            long now = boundary + offset;
            boolean overdue = ForayDueRule.isOverdue(0, boundary, now);
            boolean dueSoon = ForayDueRule.isDueSoon(0, boundary, now);
            assertFalse(overdue && dueSoon, "offset=" + offset + " 时不能同时逾期与临期");
        }
    }

    @Test
    @DisplayName("执行中状态集合：仅 未开始/进行中/受阻 参与统计，已完成与已取消不参与")
    void onlyOpenStatusesParticipate() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        long overdueNow = boundary + 3_600_000L;
        assertTrue(ForayDueRule.isOverdue(0, boundary, overdueNow), "未开始应参与");
        assertTrue(ForayDueRule.isOverdue(1, boundary, overdueNow), "进行中应参与");
        assertTrue(ForayDueRule.isOverdue(2, boundary, overdueNow), "受阻应参与");
        assertFalse(ForayDueRule.isOverdue(3, boundary, overdueNow),
                "已完成的陈年事项不得继续显示逾期（旧门户曾因此把逾期数算歪）");
        assertFalse(ForayDueRule.isOverdue(4, boundary, overdueNow), "已取消不参与");
        assertNull(ForayAcceptResultEnum.of(null));
    }

    @Test
    @DisplayName("final_status 为 null（历史脏数据）不参与统计，不抛异常")
    void nullStatusIsNotOpen() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertFalse(ForayTaskStatusEnum.isOpen(null));
        assertFalse(ForayDueRule.isOverdue(null, boundary, boundary + 1));
        assertFalse(ForayDueRule.isDueSoon(null, boundary, boundary - 1));
    }

    @Test
    @DisplayName("时区固定 Asia/Shanghai：同一本地时刻不随系统默认时区漂移")
    void zoneIsFixedToShanghai() {
        assertEquals(ZoneId.of("Asia/Shanghai"), ForayDueRule.ZONE);
        LocalDateTime due = LocalDateTime.of(2026, 12, 1, 9, 0);
        long expected = due.atZone(ZONE).toInstant().toEpochMilli();
        assertEquals(expected, ForayDueRule.dueBoundary(null, due, ForayTimePrecisionEnum.EXACT_TIME));
        // Asia/Shanghai 常年 UTC+8，跨年份一致
        assertEquals(Instant.parse("2026-12-01T01:00:00Z").toEpochMilli(), expected);
    }

    @Test
    @DisplayName("Instant 重载与毫秒重载口径一致")
    void instantOverloadsMatchMillis() {
        long boundary = millis(LocalDateTime.of(2026, 12, 1, 0, 0));
        Instant now = Instant.ofEpochMilli(boundary - 3_600_000L);
        assertEquals(ForayDueRule.isDueSoon(1, boundary, now.toEpochMilli()),
                ForayDueRule.isDueSoon(1, boundary, now));
        assertEquals(ForayDueRule.isOverdue(1, boundary, now.toEpochMilli()),
                ForayDueRule.isOverdue(1, boundary, now));
    }

}