package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.format.support.DefaultFormattingConversionService;
import org.springframework.validation.DataBinder;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * M3：{@code punch/my-page} 的 {@code punchTime} 是 GET query 里的区间数组，
 * 必须同时接受 {@code yyyy-MM-dd HH:mm:ss}（前端习惯）与 ISO {@code yyyy-MM-ddTHH:mm:ss}（既有调用方）。
 */
class ForayAttendancePunchPageReqVOTest {

    private static final LocalDateTime DAY_START = LocalDateTime.of(2026, 11, 30, 0, 0, 0);
    private static final LocalDateTime DAY_END = LocalDateTime.of(2026, 12, 6, 23, 59, 59);

    @Test
    @DisplayName("punchTime：空格与 ISO 两种写法绑定出同样的一对时刻")
    void punchTimeAcceptsBothFormats() {
        ForayAttendancePunchPageReqVO space = bind("2026-11-30 00:00:00", "2026-12-06 23:59:59");
        ForayAttendancePunchPageReqVO iso = bind("2026-11-30T00:00:00", "2026-12-06T23:59:59");

        assertNotNull(space.getPunchTime(), "空格写法不应该绑定失败");
        assertArrayEquals(new LocalDateTime[]{DAY_START, DAY_END}, space.getPunchTime());
        assertNotNull(iso.getPunchTime(), "ISO 写法不应该绑定失败");
        assertArrayEquals(space.getPunchTime(), iso.getPunchTime());
    }

    @Test
    @DisplayName("punchTime：只传一个时刻时退化成单值的区间（与 SQL 优化版区间条件同一语义）")
    void punchTimeAcceptsSingleValue() {
        ForayAttendancePunchPageReqVO reqVO = bind("2026-11-30 00:00:00");

        assertArrayEquals(new LocalDateTime[]{DAY_START}, reqVO.getPunchTime());
    }

    @Test
    @DisplayName("punchTime：不传时保持 null，不会变成空数组或某个默认时刻")
    void punchTimeAbsentStaysNull() {
        ForayAttendancePunchPageReqVO reqVO = new ForayAttendancePunchPageReqVO();
        assertNull(reqVO.getPunchTime());
    }

    @Test
    @DisplayName("punchTime：只有一个空上界时按单值处理，不会退化成 open-ended 区间")
    void punchTimeSingleValueKeepsOtherSideNull() {
        ForayAttendancePunchPageReqVO reqVO = bind("2026-11-30 00:00:00", "");

        assertArrayEquals(new LocalDateTime[]{DAY_START, null}, reqVO.getPunchTime(),
                "空串解析成 null 元素，上下界判断由 Mapper 的 != null 兜住");
    }

    @Test
    @DisplayName("punchTime：格式不符 / 字段越界 / 不存在的日期都会被绑定器判为 typeMismatch，值保持 null")
    void punchTimeInvalidValueFails() {
        for (String value : new String[]{"2026/12/01 10:00:00", "2026-11-30 25:00:00",
                "2026-11-30", "2026-02-30 10:00:00", "not-a-date"}) {
            assertRejected(value);
        }
    }

    @Test
    @DisplayName("punchTime：数组里只要有一个值解析不了，整段区间就作废（不会静默丢弃半截）")
    void punchTimeRejectsWholeRangeWhenOneValueInvalid() {
        assertRejected("2026-11-30 00:00:00", "2026/12/06 23:59:59");
    }

    // ==================== 辅助 ====================

    /**
     * 绑定器把解析失败记成 typeMismatch 字段错误（Spring MVC 随后据此回 400），值保持 null。
     */
    private static void assertRejected(String... punchTimeValues) {
        ForayAttendancePunchPageReqVO reqVO = new ForayAttendancePunchPageReqVO();
        DataBinder binder = bind(reqVO, punchTimeValues);

        assertNull(reqVO.getPunchTime(), "非法输入不应绑出半个区间: " + String.join(",", punchTimeValues));
        assertNotNull(binder.getBindingResult().getFieldError("punchTime"),
                "应当记录 typeMismatch: " + String.join(",", punchTimeValues));
    }

    private static ForayAttendancePunchPageReqVO bind(String... punchTimeValues) {
        ForayAttendancePunchPageReqVO reqVO = new ForayAttendancePunchPageReqVO();
        bind(reqVO, punchTimeValues);
        return reqVO;
    }

    private static DataBinder bind(ForayAttendancePunchPageReqVO reqVO, String... punchTimeValues) {
        DataBinder binder = new DataBinder(reqVO);
        binder.setConversionService(new DefaultFormattingConversionService());
        binder.bind(new MutablePropertyValues(Map.of("punchTime", punchTimeValues)));
        return binder;
    }

}
