package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 打卡类型枚举（对应 {@code foray_attendance_punch.punch_type}）。
 *
 * <p>打卡事件是「签到 / 签退」两种事实，不存时长；时长由纯函数按签到签退配对现算，
 * 见 {@code ForayAttendanceCalculator}。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendancePunchTypeEnum {

    CHECK_IN(1, "签到"),
    CHECK_OUT(2, "签退");

    /**
     * 类型
     */
    private final Integer type;
    /**
     * 名字
     */
    private final String name;

    public static ForayAttendancePunchTypeEnum valueOf(Integer type) {
        return Arrays.stream(values())
                .filter(item -> item.getType().equals(type))
                .findFirst()
                // 非法枚举值直接拒绝：落库前拦住，比结算时才发现脏数据便宜得多
                .orElseThrow(() -> new IllegalArgumentException("未知的打卡类型：" + type));
    }

}