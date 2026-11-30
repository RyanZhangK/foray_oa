package cn.foray.oa.module.attendance.business;

import java.time.LocalDateTime;

/**
 * 一次打卡会话（签到 + 签退）的只读输入行。
 *
 * <p>这就是 {@code foray_attendance_punch} 表的一行：{@code checkInAt} 必有，
 * {@code checkOutAt} 可以为空（还没签退，或者远端同步只来了签到）。
 * 纯函数不认识数据库、也不认识 yudao，只认这两个时刻。
 *
 * @param checkInAt  签到时刻（业务时区下的墙上时间，不含时区对象）
 * @param checkOutAt 签退时刻；未签退为 {@code null}
 */
public record ForayAttendancePunchRow(LocalDateTime checkInAt, LocalDateTime checkOutAt) {

    /**
     * 压缩构造：签到时刻是这一行存在的理由，为空的记录不该被造出来。
     */
    public ForayAttendancePunchRow {
        if (checkInAt == null) {
            throw new IllegalArgumentException("签到时刻不能为空");
        }
    }

    /**
     * 这一段是否闭合。
     */
    public boolean isClosed() {
        return checkOutAt != null;
    }
}