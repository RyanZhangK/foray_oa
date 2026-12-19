package cn.iocoder.yudao.module.foray.attendance.service.week;

import java.time.LocalDate;

/**
 * 用户 + 考勤周（周一）的组合键。
 */
public record ForayAttendanceUserWeek(Long userId, LocalDate weekStartDate) {
}
