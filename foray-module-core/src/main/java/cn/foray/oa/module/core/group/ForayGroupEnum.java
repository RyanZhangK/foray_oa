package cn.foray.oa.module.core.group;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Foray 战队的五个组别口径（plan.md 第 7 节第 3 条已拍板）。
 *
 * <p>为什么直接用枚举而不是一张配置表：
 * <ol>
 *   <li>组别是战队组织架构的一部分，五个组由旧门户 {@code app/portal/normalize.py} 的
 *       {@code GROUPS = ["机械","硬件","电控","算法","运营"]} 写死，不是运营人员随手增删的数据；</li>
 *   <li>组别同时被三处消费——yudao 的部门播种、按组菜单可见性、前端导航过滤，
 *       枚举是唯一能保证「三处同一份顺序」的载体；</li>
 *   <li>真正的可变部分是「组 ↔ 成员」，那部分落在 yudao 的 {@code system_dept} /
 *       {@code system_user_post} 上，跑 {@link ForayGroupMappingService#seed()} 播种即可。</li>
 * </ol>
 *
 * <p>顺序必须与旧门户一致：旧门户的成员统计、花名册排序、考勤看板都按这个顺序展示，
 * 顺序一变历史报表的分组就错位了。
 */
@Getter
@AllArgsConstructor
public enum ForayGroupEnum {

    MECHANICAL("机械", "MECHANICAL", "MEC", 1),
    HARDWARE("硬件", "HARDWARE", "HW", 2),
    CONTROL("电控", "CONTROL", "EC", 3),
    ALGORITHM("算法", "ALGORITHM", "ALG", 4),
    OPERATION("运营", "OPERATION", "OPS", 5);

    /**
     * 组名，与旧门户 {@code GROUPS} 逐字一致（中文展示、飞书通讯录里的部门名也用这个）。
     */
    private final String name;

    /**
     * 英文代号，前端 {@code data-group} 属性与主题钩子用它，避免中文出现在 CSS 选择器里。
     */
    private final String code;

    /**
     * 组代号缩写，用于生成岗位编码（{@code foray-group-mec}）与日志，长度固定 3 位。
     */
    private final String shortCode;

    /**
     * 展示顺序，从 1 开始，对应 yudao {@code system_dept.sort} 的取值。
     */
    private final Integer sort;

    /**
     * 岗位编码前缀。yudao 的岗位（post）编码要求唯一，这里统一用 {@code foray-group-} 前缀
     * 与官方示例岗位（{@code se} / {@code user} / {@code HR}）区分开。
     */
    public static final String POST_CODE_PREFIX = "foray-group-";

    /**
     * 组别在 yudao 部门树里的父部门名称。旧门户没有「战队」这一层，这里补一个容器部门，
     * 让五个组挂在同一个父节点下，管理员在部门树里一眼能看出这是 OA 的组别而不是公司部门。
     */
    public static final String DEPT_ROOT_NAME = "Foray 战队";

    /**
     * 按旧门户顺序返回全部组别。返回的是不可变列表，调用方不要试图增删。
     */
    public static List<ForayGroupEnum> list() {
        return Arrays.asList(values());
    }

    /**
     * 按组名查组别，未命中返回 {@code null}（不抛异常：调用方多半是在做「这个人属于哪个组」的
     * 宽容匹配，抛异常会让一条脏数据拖垮整个列表接口）。
     */
    public static ForayGroupEnum ofName(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        for (ForayGroupEnum group : values()) {
            if (group.name.equals(trimmed)) {
                return group;
            }
        }
        return null;
    }

    /**
     * 按英文代号查组别，未命中返回 {@code null}。
     */
    public static ForayGroupEnum ofCode(String code) {
        if (code == null) {
            return null;
        }
        String trimmed = code.trim();
        for (ForayGroupEnum group : values()) {
            if (group.code.equalsIgnoreCase(trimmed)) {
                return group;
            }
        }
        return null;
    }

    /**
     * 该组对应的 yudao 岗位编码。
     */
    public String getPostCode() {
        return POST_CODE_PREFIX + shortCode.toLowerCase();
    }

    /**
     * 该组对应的 yudao 部门名称。旧门户用「机械」这种裸组名当分组键，
     * 新系统落成部门时保留裸组名，父部门才是「Foray 战队」，避免部门名重复。
     */
    public String getDeptName() {
        return name;
    }

    /**
     * 是否就是给定的组名（容忍首尾空白）。
     */
    public boolean matchesName(String candidate) {
        return candidate != null && name.equals(candidate.trim());
    }

    /**
     * 是否就是给定的岗位编码（大小写不敏感，容忍首尾空白）。
     */
    public boolean matchesPostCode(String candidate) {
        return candidate != null && Objects.equals(getPostCode(), candidate.trim().toLowerCase());
    }

}