package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.module.foray.schedule.service.time.ForayDueRule;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;

/**
 * 日程时间换算的公共入口。
 *
 * <p>只做两件事：epoch 毫秒与 {@link LocalDateTime} 的互转，并且
 * <b>固定用 {@link ForayDueRule#ZONE}（Asia/Shanghai）</b>。
 * 这不是多此一举：提醒触发时刻是毫秒级比对，一旦某处退化成系统默认时区，
 * 换一台时区不同的机器整体就会偏移 8 小时，而且要等到「提醒早发了半天」才会被发现。
 *
 * @author foray
 */
public final class ForayScheduleTimeHelper {

    private ForayScheduleTimeHelper() {
    }

    /**
     * epoch 毫秒 → 业务时区的本地时间。
     */
    public static LocalDateTime toLocalDateTime(Long millis) {
        if (millis == null) {
            return null;
        }
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ForayDueRule.ZONE);
    }

    /**
     * 本地时间 → epoch 毫秒（按业务时区解释）。
     */
    public static Long toEpochMilli(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        return ZonedDateTime.of(time, ForayDueRule.ZONE).toInstant().toEpochMilli();
    }

    /**
     * 是否纯日期口径（00:00 起、23:59 止），用于响应里回填 allDay。
     */
    public static boolean isDateOnlyBoundary(LocalDateTime start, LocalDateTime end) {
        return start != null && end != null
                && start.toLocalTime().equals(LocalTime.MIDNIGHT)
                && end.toLocalTime().equals(LocalTime.of(23, 59));
    }

}