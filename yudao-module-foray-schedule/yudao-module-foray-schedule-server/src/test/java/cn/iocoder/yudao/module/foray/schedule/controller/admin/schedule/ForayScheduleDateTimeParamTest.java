package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.support.DefaultFormattingConversionService;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * M2：日程接口的时间范围参数必须同时接受 {@code yyyy-MM-dd HH:mm:ss}（前端习惯）与
 * ISO {@code yyyy-MM-ddTHH:mm:ss}（既有调用方）。
 *
 * <p>直接对真实的 {@link DefaultFormattingConversionService}（Spring MVC 绑定请求参数与 POJO 属性时用的同一个）
 * 断言，没有注解的参数用 {@code null} 作对照，避免测试跟着实现一起漂移。
 */
class ForayScheduleDateTimeParamTest {

    private static final LocalDateTime RANGE_START = LocalDateTime.of(2026, 12, 1, 0, 0, 0);
    private static final LocalDateTime RANGE_END = LocalDateTime.of(2026, 12, 31, 23, 59, 59);

    @Test
    @DisplayName("时间范围参数：空格与 ISO 两种写法都解析成同一个值")
    void rangeParamsAcceptBothFormats() throws NoSuchMethodException {
        MethodParameter startParameter = parameter("getScheduleListByTimeRange", "rangeStart");

        assertEquals(RANGE_START, convert(startParameter, "2026-12-01 00:00:00"));
        assertEquals(RANGE_START, convert(startParameter, "2026-12-01T00:00:00"));
        assertEquals(RANGE_END, convert(parameter("getScheduleSummary", "rangeEnd"), "2026-12-31 23:59:59"));
        assertEquals(RANGE_END, convert(parameter("getScheduleSummary", "rangeEnd"), "2026-12-31T23:59:59"));
    }

    @Test
    @DisplayName("时间范围参数：三个接口（列表 / 按人 / 汇总）都带上了两种写法")
    void everyTimeRangeEndpointAcceptsBothFormats() throws NoSuchMethodException {
        String[] methods = {"getScheduleListByTimeRange", "getScheduleListByUserAndPeriod", "getScheduleSummary"};
        for (String method : methods) {
            for (String name : new String[]{"rangeStart", "rangeEnd"}) {
                MethodParameter parameter = parameter(method, name);
                DateTimeFormat format = parameter.getParameterAnnotation(DateTimeFormat.class);
                assertNotNull(format, method + "." + name + " 缺少 @DateTimeFormat");
                assertEquals(FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, format.pattern());
                assertNotEquals(0, format.fallbackPatterns().length, method + "." + name + " 缺少 ISO fallback");
            }
        }
    }

    @Test
    @DisplayName("没有注解的时间参数保持原样：只认 ISO，空格写法仍然解析失败")
    void unannotatedParameterKeepsDefaultBehavior() throws NoSuchMethodException {
        MethodParameter plain = new MethodParameter(
                ForayScheduleDateTimeParamTest.class.getDeclaredMethod("plain", LocalDateTime.class), 0);
        assertNull(plain.getParameterAnnotation(DateTimeFormat.class));

        assertEquals(RANGE_START, convert(plain, "2026-12-01T00:00:00"));
        assertThrows(Exception.class, () -> convert(plain, "2026-12-01 00:00:00"));
    }

    @Test
    @DisplayName("非法值不会被宽容：24:00:00 / 2 月 30 日 直接报错")
    void invalidValuesFail() throws NoSuchMethodException {
        MethodParameter startParameter = parameter("getScheduleSummary", "rangeStart");

        assertThrows(Exception.class, () -> convert(startParameter, "2026-12-01 24:00:00"));
        assertThrows(Exception.class, () -> convert(startParameter, "2026-02-30 10:00:00"));
        assertThrows(Exception.class, () -> convert(startParameter, "2026-12-01"));
    }

    // ==================== 辅助 ====================

    private static final DefaultFormattingConversionService SERVICE = new DefaultFormattingConversionService();

    @SuppressWarnings("unused")
    private static void plain(LocalDateTime time) {
    }

    private static MethodParameter parameter(String method, String name) throws NoSuchMethodException {
        for (Method candidate : ForayScheduleController.class.getDeclaredMethods()) {
            if (!candidate.getName().equals(method)) {
                continue;
            }
            for (int i = 0; i < candidate.getParameterCount(); i++) {
                MethodParameter parameter = new MethodParameter(candidate, i);
                RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
                if (requestParam != null && requestParam.value().equals(name)) {
                    return parameter;
                }
            }
        }
        throw new NoSuchMethodException(method + "#" + name);
    }

    private Object convert(MethodParameter parameter, String text) {
        return SERVICE.convert(text, TypeDescriptor.forObject(text), new TypeDescriptor(parameter));
    }

}