package cn.iocoder.yudao.module.foray.attendance.business;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 某一天（按北京时区日期分界）的考勤结论。
 *
 * <p>「按日期切分」是本类存在的全部理由：晚 21:00 签到、次日 05:00 签退的夜班，
 * 不能在周一记 8 小时、周二记 0 小时，而要按日期分界切成周一 3 小时 + 周二 5 小时。
 * {@code firstCheckInAt} / {@code lastCheckOutAt} 保留原始边界时刻，方便页面回显
 * 「这一天的第一段从几点开始」；{@code spans} 保留切分后的每一段，配合
 * {@code openSessions} 说明哪些段是「跨了日界待续」。
 *
 * <p>{@code hours} 是四位小数的绝对值，与 {@code foray_attendance_weekly_summary.worked_hours}
 * 的 {@code decimal(10,4)} 一致——四舍五入只在最后一步做一次，中间全程不丢精度。
 *
 * <p>纯函数：零 Spring / MyBatis 依赖，见 {@code .dsh-tmp/attendance-spec.md} §2。
 *
 * @param day            业务日期（Asia/Shanghai）
 * @param hours          该日有效时长
 * @param spans          按日期分界切分后的时长片段（同日内可以多段）
 * @param closedSessions 该日内闭合（签到签退都完整且不倒挂）的会话数
 * @param openSessions   该日内签了到还没签退的会话数
 * @param firstCheckInAt 该日最早的签到时刻；无签到为 {@code null}
 * @param lastCheckOutAt 该日最晚的签退时刻；无签退、或签退早于签到为 {@code null}
 */
public record ForayAttendanceDayRow(LocalDate day,
                                    BigDecimal hours,
                                    List<BigDecimal> spans,
                                    int closedSessions,
                                    int openSessions,
                                    LocalDateTime firstCheckInAt,
                                    LocalDateTime lastCheckOutAt) {

    /**
     * 压缩构造：列表字段一律冻结成不可变副本，避免调用方事后改动影响已算好的结果。
     */
    public ForayAttendanceDayRow {
        spans = spans == null ? List.of() : List.copyOf(spans);
        hours = hours == null ? BigDecimal.ZERO : hours;
    }

    /**
     * 该日是否算「异常」：这一天还有未闭合的会话（签了到没签退）。
     *
     * <p>口径来源是用户拍板的「严格：必须有完整签到签退才计时长」——漏了签退，
     * 那一天就是异常日，不靠人工补时长蒙混过去。异常按天计数，一天无论漏签几次只记 1。
     *
     * <p>刻意不把「签退早于签到」算进来：那种行在数据库里本就该被约束挡住，
     * 真出现了时长就是 0，也不需要额外提示——避免同一个问题在页面上报两次。
     */
    public boolean isAbnormal() {
        return openSessions > 0;
    }
}