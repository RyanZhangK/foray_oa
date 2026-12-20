package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 假勤申请状态枚举（对应 {@code foray_attendance_request.status}，OA-11a 契约 §4）。
 *
 * <p>状态机：PENDING → APPROVED / REJECTED / WITHDRAWN；终态不可回退，驳回后只能「新键重提」并关联原单。
 * 审批通过才生效：只有 APPROVED 的申请会产生请假行 / 补卡行。
 */
@Getter
@AllArgsConstructor
public enum AttendanceRequestStatusEnum {

    PENDING("PENDING", "审批中"),
    APPROVED("APPROVED", "已通过"),
    REJECTED("REJECTED", "已驳回"),
    WITHDRAWN("WITHDRAWN", "已撤回");

    /**
     * 状态编码（落库值与接口响应一致）
     */
    private final String status;
    /**
     * 名字
     */
    private final String name;

    public static AttendanceRequestStatusEnum fromStatus(String status) {
        return Arrays.stream(values())
                .filter(item -> item.getStatus().equals(status))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的假勤申请状态：" + status));
    }

    public static boolean isPending(String status) {
        return PENDING.getStatus().equals(status);
    }

}
