package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 假勤申请类型枚举（对应 {@code foray_attendance_request.type}，OA-11a 契约 §4）。
 *
 * <p>LEAVE=请假（起止时间必填，审批通过后一天一行写入 {@code foray_attendance_leave}）；
 * CORRECTION=补卡（目标打卡时刻与类型必填，审批通过后写入 {@code foray_attendance_punch}）。
 * 两种类型在审批通过前都不产生任何考勤效果，审批通过才生效。
 */
@Getter
@AllArgsConstructor
public enum AttendanceRequestTypeEnum {

    LEAVE("LEAVE", "请假"),
    CORRECTION("CORRECTION", "补卡");

    /**
     * 类型编码（落库值与接口入参一致）
     */
    private final String type;
    /**
     * 名字
     */
    private final String name;

    public static AttendanceRequestTypeEnum fromType(String type) {
        return Arrays.stream(values())
                .filter(item -> item.getType().equals(type))
                .findFirst()
                // 非法类型直接拒绝：落库前拦住，比审批回调时才发现脏数据便宜得多
                .orElseThrow(() -> new IllegalArgumentException("未知的假勤申请类型：" + type));
    }

}
