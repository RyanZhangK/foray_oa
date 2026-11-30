package cn.foray.oa.server.service.migration.legacy;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 旧飞书 Base 里参与迁移的表，以及它们的迁移顺序。
 *
 * <p>顺序不是随便排的（docs/stage0-id-mapping.md §2.1）：
 * <pre>projects → roster → milestones/schedule → tasks → duty/procurement</pre>
 * 先有项目才有事项的项目引用，先有人员才有负责人/参与人。
 *
 * <p>{@link #getLegacyTable()} 是写进 {@code foray_legacy_id_map.legacy_table} 的**语义键**，
 * 不随飞书表名变化：真实导出的 app_token / table_id 是每赛季一换的，
 * 用它当键会让每个赛季的映射互相看不见。真实表名放在
 * {@code foray.migration.sample.*} 之外的字典里，由运维按需绑定。
 */
@Getter
@AllArgsConstructor
public enum LegacyTable {

    PROJECTS("projects", "foray_project", "项目"),
    ROSTER("roster", "system_users", "花名册"),
    MILESTONES("milestones", "foray_milestone", "里程碑"),
    SCHEDULE("schedule", "foray_schedule", "日程"),
    TASKS("tasks", "foray_task", "事项"),
    DUTY("duty", "foray_attendance_duty", "值日"),
    PROCUREMENT("procurement", "foray_procurement", "物资采购");

    /**
     * 语义键，落 {@code foray_legacy_id_map.legacy_table}。
     */
    private final String legacyTable;

    /**
     * 主要写入的新表；子表（事项的附项目、日程的参与组）不在这里列。
     */
    private final String targetTable;

    private final String label;

    /**
     * 按 {@link #values()} 声明的顺序即迁移顺序，索引越小越先迁。
     */
    public int getOrder() {
        return ordinal();
    }

    public static LegacyTable ofCode(String legacyTable) {
        if (legacyTable == null) {
            return null;
        }
        String trimmed = legacyTable.trim();
        return Arrays.stream(values())
                .filter(item -> item.legacyTable.equalsIgnoreCase(trimmed))
                .findFirst()
                .orElse(null);
    }

    /**
     * 前置表：迁移本表之前必须先把它们迁完。
     *
     * <p>{@code tasks} 依赖 {@code projects} 与 {@code roster}；{@code duty} 与
     * {@code procurement} 依赖 {@code roster}（人要能对上）与 {@code projects}（采购单可挂项目）；
     * {@code milestones} 与 {@code schedule} 依赖 {@code projects}。
     */
    public LegacyTable[] getPrerequisites() {
        return switch (this) {
            case PROJECTS, ROSTER -> new LegacyTable[0];
            case MILESTONES, SCHEDULE, TASKS -> new LegacyTable[]{PROJECTS, ROSTER};
            case DUTY, PROCUREMENT -> new LegacyTable[]{PROJECTS, ROSTER};
        };
    }

}