package cn.iocoder.yudao.module.foray.attendance.business;

import java.time.LocalDateTime;

/**
 * 一条打卡事件（配对前的原始形态）。
 *
 * <p>纯函数层不认识数据库，只认「id + 时刻 + 是签到还是签退」。
 * 已作废（{@code voided}）的记录在查询层就被过滤掉了，不会进到这里。
 *
 * @param id      主键，仅用于同一时刻多条事件时的稳定排序（可空）
 * @param time    事件时刻（北京时间墙上时间）
 * @param type    事件类型，见 {@link ForayAttendancePunchType}
 */
public record ForayAttendancePunchEvent(Long id, LocalDateTime time, ForayAttendancePunchType type) {

    public ForayAttendancePunchEvent {
        if (time == null) {
            throw new IllegalArgumentException("打卡时刻不能为空");
        }
        if (type == null) {
            throw new IllegalArgumentException("打卡类型不能为空");
        }
    }

    /** 打卡事件类型的极简视图，避免纯函数层依赖 api 模块的枚举常量位置。 */
    public enum ForayAttendancePunchType {
        /** 签到（上班）。 */
        CHECK_IN,
        /** 签退（下班）。 */
        CHECK_OUT
    }

    /** 便捷构造：签到。 */
    public static ForayAttendancePunchEvent checkIn(Long id, LocalDateTime time) {
        return new ForayAttendancePunchEvent(id, time, ForayAttendancePunchType.CHECK_IN);
    }

    /** 便捷构造：签退。 */
    public static ForayAttendancePunchEvent checkOut(Long id, LocalDateTime time) {
        return new ForayAttendancePunchEvent(id, time, ForayAttendancePunchType.CHECK_OUT);
    }

    /**
     * 便捷构造：按数据库里的打卡类型（1 签到 / 2 签退）构造事件。
     *
     * <p>映射放在这里而不是 service 里，是为了让「类型编号 → 事件语义」只有一处定义；
     * 未知类型直接抛 {@link IllegalArgumentException}，宁可炸也不静默丢弃一条打卡。
     */
    public static ForayAttendancePunchEvent of(Long id, LocalDateTime time, Integer punchType) {
        if (punchType == null) {
            throw new IllegalArgumentException("打卡类型不能为空");
        }
        if (punchType != 1 && punchType != 2) {
            throw new IllegalArgumentException("未知的打卡类型: " + punchType);
        }
        return new ForayAttendancePunchEvent(id, time,
                punchType == 1 ? ForayAttendancePunchType.CHECK_IN : ForayAttendancePunchType.CHECK_OUT);
    }

    /** 是否签到。 */
    public boolean isCheckIn() {
        return type == ForayAttendancePunchType.CHECK_IN;
    }

    /** 是否签退。 */
    public boolean isCheckOut() {
        return type == ForayAttendancePunchType.CHECK_OUT;
    }
}