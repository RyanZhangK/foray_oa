package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 请假类型枚举（对应 {@code foray_attendance_leave.kind}）。
 *
 * <p>请假按「天」登记、不接 BPM：登记即生效，删除即撤销；周结算时只关心「哪几天请假」，
 * 类型仅用于展示与统计。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendanceLeaveKindEnum {

    PERSONAL(1, "事假"),
    SICK(2, "病假"),
    OFFICIAL(3, "公出"),
    OTHER(4, "其他");

    /**
     * 类型
     */
    private final Integer kind;
    /**
     * 名字
     */
    private final String name;

    public static ForayAttendanceLeaveKindEnum valueOf(Integer kind) {
        return Arrays.stream(values())
                .filter(item -> item.getKind().equals(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的请假类型：" + kind));
    }

}