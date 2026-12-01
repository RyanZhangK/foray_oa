package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 打卡状态枚举（对应 {@code foray_attendance_punch.status}）。
 *
 * <p>更正不物理删除、也不原地改数据：原始行置 {@link #VOIDED}，再插入一条
 * {@code source=CORRECTION}、{@code corrected_from_id=原 id} 的新行，保证「谁改了什么」可追溯。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendancePunchStatusEnum {

    NORMAL(0, "正常"),
    VOIDED(1, "已作废");

    /**
     * 状态
     */
    private final Integer status;
    /**
     * 名字
     */
    private final String name;

    public static ForayAttendancePunchStatusEnum valueOf(Integer status) {
        return Arrays.stream(values())
                .filter(item -> item.getStatus().equals(status))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的打卡状态：" + status));
    }

}