package cn.iocoder.yudao.module.foray.attendance.business;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 一次打卡会话（签到 + 签退）的只读输入行。
 *
 * <p>这就是 {@code foray_attendance_punch} 表配对后的一行：{@code checkInAt} 必有，
 * {@code checkOutAt} 可以为空（还没签退，或者远端同步只来了签到）。
 * 纯函数不认识数据库、也不认识 yudao，只认这两个时刻。
 *
 * <p>还有第三种形态：<b>游离签退</b>——当天有一条签退，但前面没有对应的签到
 * （用户先点了「下班」、或上班那次没打上）。它不是「一段会话」，而是一条异常事实：
 * 所以它保留签退时刻，签到时刻为 {@code null}，并且<b>永远不计时长</b>。
 * 把它的签到伪造为 00:00 是绝不能做的事：那会让页面上的「当天最早签到」变成一个假值，
 * 而假数据比缺数据更难排查。
 *
 * @param checkInAt  签到时刻（业务时区下的墙上时间）；游离签退为 {@code null}
 * @param checkOutAt 签退时刻；未签退为 {@code null}
 */
public record ForayAttendancePunchRow(LocalDateTime checkInAt, LocalDateTime checkOutAt) {

    /**
     * 压缩构造：至少得有一个时刻，两个都空的记录不该被造出来。
     *
     * <p>签退不晚于签到（倒挂 / 零长）的行<b>允许存在但不计时长</b>，见 {@link #isValidSession()}：
     * 数据脏的时候，整批结算不应该因为一条倒挂记录就抛异常，
     * 而应该在逐日明细里如实显示 0 小时，让人一眼看出「这天有问题」。
     */
    public ForayAttendancePunchRow {
        if (checkInAt == null && checkOutAt == null) {
            throw new IllegalArgumentException("签到与签退时刻不能同时为空");
        }
    }

    /**
     * 是否为游离签退（只有签退、没有签到）。
     */
    public boolean isOrphanCheckOut() {
        return checkInAt == null;
    }

    /**
     * 这一段的锚定日期：签到优先，游离签退取签退。
     */
    public LocalDate anchorDay() {
        return (checkInAt != null ? checkInAt : checkOutAt).toLocalDate();
    }

    /**
     * 这一段是否闭合。
     */
    public boolean isClosed() {
        return checkInAt != null && checkOutAt != null;
    }

    /**
     * 是否为一段有效会话：签到签退都在，且签退严格晚于签到。
     */
    public boolean isValidSession() {
        return isClosed() && checkOutAt.isAfter(checkInAt);
    }
}