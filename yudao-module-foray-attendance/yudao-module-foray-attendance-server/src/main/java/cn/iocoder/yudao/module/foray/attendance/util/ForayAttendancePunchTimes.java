package cn.iocoder.yudao.module.foray.attendance.util;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 打卡时间的边界判断（纯函数，便于单测直接对拍）。
 *
 * <p>为什么不放在 Service 里：这些判断只依赖「时刻 + 当前时刻」，与数据库、登录态无关；
 * 抽出来后可以用固定时钟精确测试边界（59 秒 vs 61 秒），不用起 Spring 上下文。
 */
public final class ForayAttendancePunchTimes {

    /**
     * 允许的时钟漂移：超过这个量级的「未来打卡」说明客户端时间不准或有意伪造。
     */
    public static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);

    private ForayAttendancePunchTimes() {
    }

    /**
     * 是否超出允许的未来漂移范围。
     */
    public static boolean isTooFarInFuture(LocalDateTime time, LocalDateTime now) {
        if (time == null) {
            return false;
        }
        return time.isAfter(now.plus(FUTURE_TOLERANCE));
    }

    /**
     * 是否早于 {@code from}。
     */
    public static boolean isBefore(LocalDateTime time, LocalDateTime from) {
        return time != null && from != null && time.isBefore(from);
    }

}
