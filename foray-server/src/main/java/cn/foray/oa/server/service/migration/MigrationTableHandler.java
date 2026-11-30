package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;

import java.util.Collection;
import java.util.List;

/**
 * 一张旧表 → 一张新表的迁移处理器。
 *
 * <p>为什么做成接口而不是一个大 switch：迁移顺序由 {@link LegacyTable} 的依赖决定，
 * 运行器只负责「按顺序遍历、开批次、记账」，每张表的字段换算差异极大
 * （项目只有状态和日期，事项牵扯项目/人员/枚举/附件），塞进一个类必然失控。
 *
 * <p>约定：{@link #migrate} 只负责把一条旧记录落成新记录 + 返回目标 id，
 * <b>不</b>负责登记映射、不负责记 issue——那是 {@link ForayLegacyMigrator} 的事，
 * 这样才能保证「业务行落库」和「映射登记」在同一事务里，且所有表口径一致。
 */
public interface MigrationTableHandler {

    /**
     * 本处理器负责的旧表。
     */
    LegacyTable table();

    /**
     * 迁移一条旧记录，返回写入的新记录主键。
     *
     * <p>实现里需要回查「已存在则复用」的场景（断点重跑窗口），
     * 用 {@link LegacyLookup} 而不是自己去写 SQL。
     *
     * @param record 旧记录（已解析的字段单元格）
     * @param ctx    迁移上下文：批次号、人员解析结果、组别映射、issue 收集
     * @return 新记录 id；无法落库时返回 null（调用方据此记 issue 并计入 dropped）
     */
    Long migrate(LegacyRecord record, MigrationContext ctx);

    /**
     * 一条旧记录最多能牵扯出几条新记录（用于迁移报告的「一拖多」提示）。
     *
     * <p>默认 1；花名册这种一条记录拆成多人、事项这种带附加项目的可以覆盖。
     */
    default int expectedTargetCount(LegacyRecord record) {
        return 1;
    }

    /**
     * 本表需要校验的外键列（校验阶段用），默认空。
     */
    default Collection<String> foreignKeys() {
        return List.of();
    }

}