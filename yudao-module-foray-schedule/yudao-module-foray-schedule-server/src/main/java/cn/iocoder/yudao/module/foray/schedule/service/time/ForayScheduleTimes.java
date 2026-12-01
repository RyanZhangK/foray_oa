package cn.iocoder.yudao.module.foray.schedule.service.time;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 时间解析的纯函数工具：把请求里的「日期 + 时刻 + 精度」换算成落库值与截止边界。
 *
 * <p>与 {@link ForayDueRule} 的分工：这里只做「输入 → 落库列」的归一，不判逾期；
 * 截止边界一律由 {@link ForayDueRule#dueBoundary} 计算，保证只有一处口径。
 */
public final class ForayScheduleTimes {

    private static final ZoneId ZONE = ForayDueRule.ZONE;

    private ForayScheduleTimes() {
    }

    /**
     * 本地时间 → epoch 毫秒（Asia/Shanghai）。
     */
    public static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.atZone(ZONE).toInstant().toEpochMilli();
    }

    /**
     * 本地日期 → 当日 00:00 的 epoch 毫秒（Asia/Shanghai）。
     */
    public static Long toMillis(LocalDate date) {
        return date == null ? null : date.atStartOfDay(ZONE).toInstant().toEpochMilli();
    }

}