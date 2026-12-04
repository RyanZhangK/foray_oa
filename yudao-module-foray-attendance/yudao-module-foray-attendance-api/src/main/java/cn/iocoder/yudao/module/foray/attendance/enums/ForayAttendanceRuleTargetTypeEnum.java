package cn.iocoder.yudao.module.foray.attendance.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;

import java.util.Arrays;

/**
 * 考勤规则挂靠目标类型枚举（对应 {@code foray_attendance_rule_target.target_type}）。
 *
 * <p>构造器与 getter 手写：本模块 {@code -api} 没有 Lombok 注解处理器。
 */
public enum ForayAttendanceRuleTargetTypeEnum implements ArrayValuable<String> {

    USER("USER", "用户"),
    DEPT("DEPT", "部门");

    /**
     * 挂靠类型（落库值）
     */
    private final String targetType;
    /**
     * 名字
     */
    private final String name;

    public static final String[] VALUES = Arrays.stream(values())
            .map(ForayAttendanceRuleTargetTypeEnum::getTargetType)
            .toArray(String[]::new);

    ForayAttendanceRuleTargetTypeEnum(String targetType, String name) {
        this.targetType = targetType;
        this.name = name;
    }

    public String getTargetType() {
        return targetType;
    }

    public String getName() {
        return name;
    }

    @Override
    public String[] array() {
        return VALUES;
    }

}