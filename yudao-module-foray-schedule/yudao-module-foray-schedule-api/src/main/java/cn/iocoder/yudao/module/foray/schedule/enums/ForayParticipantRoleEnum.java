package cn.iocoder.yudao.module.foray.schedule.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Set;

/**
 * 参与人角色枚举（{@code foray_schedule_participant.role}）。
 *
 * <p>角色直接决定资源级权限：
 * <ul>
 *   <li>{@link #OWNER}：负责人，可读可改可删；</li>
 *   <li>{@link #PARTICIPANT}：参与人，可读；</li>
 *   <li>{@link #WATCHER}：关注者，不发提醒、不占可见范围（<b>不可读</b>，需求原文「非 owner/参与人/管理员不可读」）。</li>
 * </ul>
 * 一个日程有且只有一个 OWNER（由 {@code PRIMARY_OWNER} 唯一键 + 逻辑删除保证），
 * 参与人 / 关注者可多个。
 *
 * @author foray
 */
@Getter
@AllArgsConstructor
public enum ForayParticipantRoleEnum implements ArrayValuable<Integer> {

    OWNER(1, "负责人"),
    PARTICIPANT(2, "参与人"),
    WATCHER(3, "关注者");

    private final Integer role;

    private final String name;

    @Override
    public Integer[] array() {
        return Arrays.stream(values()).map(ForayParticipantRoleEnum::getRole).toArray(Integer[]::new);
    }

    /**
     * 可修改日程的角色集合：仅负责人。
     */
    public static final Set<Integer> WRITABLE_ROLES = Set.of(OWNER.role);

    /**
     * 可读日程的角色集合：负责人 + 参与人（关注者不参与资源级可读判定，见需求「非 owner/参与人/管理员不可读」）。
     */
    public static final Set<Integer> READABLE_ROLES = Set.of(OWNER.role, PARTICIPANT.role);

    /**
     * 可作为「参与人」被添加的角色集合：参与人 + 关注者。
     *
     * <p>负责人不进这个集合——负责人只能通过日程的 {@code ownerUserId} 字段变更，
     * 否则会出现「加一个 OWNER 参与人，结果两个负责人」的矛盾数据。
     */
    public static final Set<Integer> NON_OWNER_ROLES = Set.of(PARTICIPANT.role, WATCHER.role);

    /**
     * 是否可读：负责人与参与人。
     */
    public static boolean isReadable(Integer role) {
        return role != null && READABLE_ROLES.contains(role);
    }

    /**
     * 是否可写：仅负责人。
     */
    public static boolean isWritable(Integer role) {
        return role != null && WRITABLE_ROLES.contains(role);
    }

    public static ForayParticipantRoleEnum of(Integer role) {
        return Arrays.stream(values())
                .filter(item -> item.role.equals(role))
                .findFirst()
                .orElse(null);
    }

}