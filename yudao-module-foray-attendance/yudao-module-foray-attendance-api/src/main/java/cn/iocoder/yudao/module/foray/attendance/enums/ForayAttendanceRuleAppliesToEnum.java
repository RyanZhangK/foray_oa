package cn.iocoder.yudao.module.foray.attendance.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;

import java.util.Arrays;

/**
 * 考勤规则适用范围枚举（对应 {@code foray_attendance_rule.applies_to}）。
 *
 * <p>放在 {@code -api} 是为了让 VO 能用 {@code @InEnum} 校验：契约里 {@code appliesTo} 只允许
 * {@code ALL} / {@code USERS} / {@code DEPTS} 三个值，校验规则与常量定义必须同源，否则改了一处漏另一处。
 *
 * <p>注意：本模块 {@code -api} 没有 Lombok 注解处理器（与既有 {@code ForayAttendancePunchSourceEnum} 一致），
 * 构造器与 getter 必须手写，写 {@code @Getter @AllArgsConstructor} 会编译失败或方法缺失。
 */
public enum ForayAttendanceRuleAppliesToEnum implements ArrayValuable<String> {

    ALL("ALL", "全部人员"),
    USERS("USERS", "指定用户"),
    DEPTS("DEPTS", "指定部门");

    /**
     * 适用范围键（落库值）
     */
    private final String appliesTo;
    /**
     * 名字
     */
    private final String name;

    public static final String[] VALUES = Arrays.stream(values())
            .map(ForayAttendanceRuleAppliesToEnum::getAppliesTo)
            .toArray(String[]::new);

    ForayAttendanceRuleAppliesToEnum(String appliesTo, String name) {
        this.appliesTo = appliesTo;
        this.name = name;
    }

    public String getAppliesTo() {
        return appliesTo;
    }

    public String getName() {
        return name;
    }

    @Override
    public String[] array() {
        return VALUES;
    }

    /**
     * 按落库值解析；未知值抛 {@link IllegalArgumentException}，由调用方决定降级策略。
     */
    public static ForayAttendanceRuleAppliesToEnum parse(String appliesTo) {
        return Arrays.stream(values())
                .filter(item -> item.getAppliesTo().equals(appliesTo))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的适用范围：" + appliesTo));
    }

}