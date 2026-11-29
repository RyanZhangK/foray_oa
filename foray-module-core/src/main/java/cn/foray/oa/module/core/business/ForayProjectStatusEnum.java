package cn.foray.oa.module.core.business;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 项目状态口径（{@code foray_project.status varchar(16)}）。
 *
 * <p>取值与旧门户 {@code app/portal/normalize.py} 的 {@code PROJECT_STATUSES =
 * ["筹备中","进行中","已结束","已归档"]} 逐字一致。库里存中文字面量而不是数字：
 * 旧门户的统计、导出、飞书回写都按中文比对，迁移阶段保留原值可以少一层换算，
 * 出问题时直接对着旧数据比对即可。
 */
@Getter
@AllArgsConstructor
public enum ForayProjectStatusEnum {

    PREPARING("筹备中", false),
    ONGOING("进行中", true),
    FINISHED("已结束", false),
    ARCHIVED("已归档", false);

    /**
     * 落库值（中文），与旧门户逐字一致。
     */
    private final String value;

    /**
     * 是否算「在办」。在办项目才会出现在默认列表与总览统计里，
     * 已结束 / 已归档的项目默认折叠。
     */
    private final boolean active;

    /**
     * 新建项目的默认状态。旧门户新建项目落在「筹备中」。
     */
    public static final ForayProjectStatusEnum DEFAULT = PREPARING;

    public static ForayProjectStatusEnum of(String value) {
        if (value == null) {
            return DEFAULT;
        }
        String trimmed = value.trim();
        return Arrays.stream(values())
                .filter(item -> item.value.equals(trimmed))
                .findFirst()
                .orElse(DEFAULT);
    }

}