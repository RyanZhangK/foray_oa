package cn.iocoder.yudao.module.foray.schedule.service.time;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 时间精度归一（纯函数）：决定一次保存之后「日期列」和「时刻列」各该留什么值。
 *
 * <p>规则来自旧 {@code dueDate / dueTime / duePrecision} 三列的关系，固定为两条：
 * <ol>
 *   <li><b>纯日期截止取次日 00:00</b>：不是把当天 00:00 当截止，见 {@link ForayDueRule#dueBoundary}；</li>
 *   <li><b>切换精度清除残留时间值</b>：切到纯日期时必须把时刻列清空；切到精确时刻而只给了日期时
 *       必须补齐时刻——否则同一行会同时挂着两种精度的值，下次读出来按哪个精度算全凭运气。</li>
 * </ol>
 */
public final class ForayScheduleTimeNormalizer {

    private ForayScheduleTimeNormalizer() {
    }

    /**
     * 归一后的时间对。
     *
     * @param precision 保存后的精度
     * @param date      日期列，纯日期时有值
     * @param time      时刻列，精确时刻时有值
     */
    public record Normalized(ForayTimePrecisionEnum precision, LocalDate date, LocalDateTime time) {
    }

    /**
     * 归一保存值。
     *
     * <p>输入约定：{@code date} 与 {@code time} 至少一个非空（调用方先校验）。
     * 若两者都给，以 {@code date} 为准并把 {@code time} 的时分秒截到 {@code date} 当天——
     * 跨天的时间输入按日期归位，避免「日期列和时刻列指向两天」的自相矛盾数据。
     *
     * @param date      使用者填写的日期，可为 null
     * @param time      使用者填写的时刻，可为 null
     * @param precision 使用者选定的精度，null 按默认精度
     * @return 归一结果
     */
    public static Normalized normalize(LocalDate date, LocalDateTime time, ForayTimePrecisionEnum precision) {
        ForayTimePrecisionEnum actual = precision == null ? ForayTimePrecisionEnum.DEFAULT : precision;
        if (date == null && time == null) {
            throw new IllegalArgumentException("日期与时刻不能同时为空");
        }
        LocalDate effectiveDate = date != null ? date : time.toLocalDate();

        if (actual == ForayTimePrecisionEnum.DATE_ONLY) {
            // 规则 2：切换精度清除残留时间值
            return new Normalized(actual, effectiveDate, null);
        }
        // 精确时刻：有时刻就归位到日期当天；只给日期时也保留时刻语义（日期 + 00:00 视为无具体时分）
        LocalDateTime effectiveTime;
        if (time == null) {
            effectiveTime = null;
        } else if (Objects.equals(time.toLocalDate(), effectiveDate)) {
            effectiveTime = time;
        } else {
            // 跨天输入：时分不变，日期以 date 为准
            effectiveTime = effectiveDate.atTime(time.toLocalTime());
        }
        return new Normalized(actual, effectiveDate, effectiveTime);
    }

    /**
     * 精度是否发生变化。
     */
    public static boolean precisionChanged(ForayTimePrecisionEnum before, ForayTimePrecisionEnum after) {
        return (before == null ? ForayTimePrecisionEnum.DEFAULT : before)
                != (after == null ? ForayTimePrecisionEnum.DEFAULT : after);
    }

}