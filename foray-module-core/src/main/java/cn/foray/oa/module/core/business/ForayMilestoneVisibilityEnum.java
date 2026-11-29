package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 里程碑可见性口径（{@code foray_milestone.visibility tinyint}）。
 *
 * <p>旧门户把里程碑分三种：正常展示、先隐藏（还没对外宣布的关键检查）、已取消。
 * 「隐藏」与「取消」的差别很重要——隐藏的里程碑仍存在于计划表里、仍参与甘特推算，
 * 只是不通知;取消的里程碑则要从推算里彻底剔除。
 */
@Getter
@AllArgsConstructor
public enum ForayMilestoneVisibilityEnum {

    VISIBLE(1, "展示", true, true),
    HIDDEN(2, "隐藏", true, false),
    CANCELLED(3, "已取消", false, false);

    private final int value;

    private final String label;

    /**
     * 是否参与甘特图 / 关键路径的推算。取消的里程碑不参与。
     */
    private final boolean countsInPlan;

    /**
     * 是否对普通成员可见。隐藏与取消的都不可见。
     */
    private final boolean visibleToMember;

    public static final ForayMilestoneVisibilityEnum DEFAULT = VISIBLE;

    public static ForayMilestoneVisibilityEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

}