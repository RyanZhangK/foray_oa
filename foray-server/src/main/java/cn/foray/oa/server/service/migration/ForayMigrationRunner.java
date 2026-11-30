package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacySampleSource;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 迁移总调度：按依赖顺序把七张旧表依次交给 {@link ForayLegacyMigrator}。
 *
 * <p>三条硬性约束（docs/stage0-id-mapping.md §2.1）：
 * <ol>
 *   <li><b>顺序不可乱</b>：项目先落库，里程碑/日程/事项才有关联可以解析；
 *       花名册先校对，人员字段才有缓存可以命中。顺序由 {@link LegacyTable#getPrerequisites()} 表达。</li>
 *   <li><b>幂等</b>：同一份导出跑第二遍，业务行不新增（映射表兜底 + 名称回查兜底），
 *       批次统计里 {@code insertedCount} 必须为 0。</li>
 *   <li><b>可断点</b>：任何一次失败之后重跑，已提交的行不会重复插入。</li>
 * </ol>
 *
 * <p>空跑（{@code dryRun}）不写业务表、不写映射、不写 issue，只把「会迁移多少、会报什么」
 * 算出来——真实数据到手前先空跑一遍，能提前发现字段对不上的地方。
 */
@Slf4j
@Service
public class ForayMigrationRunner {

    @Resource
    private LegacySampleSource sampleSource;

    @Resource
    private ForayLegacyMigrator migrator;

    @Resource
    private ForayMigrationIssueService issueService;


    @Resource
    private ForayMigrationProperties properties;

    /**
     * 按顺序迁移全部表。
     *
     * @param batchNo 批次号（同一批次号可重复跑，结果一致）
     * @param dryRun  是否空跑
     */
    public Report run(String batchNo, boolean dryRun) {
        if (batchNo == null || batchNo.isBlank()) {
            throw new IllegalArgumentException("批次号不能为空");
        }
        List<TableReport> tables = new ArrayList<>();
        MigrationContext ctx = new MigrationContext(batchNo, dryRun);
        for (LegacyTable table : orderedTables()) {
            tables.add(runTable(table, ctx, dryRun));
        }
        int unresolved = dryRun ? 0 : Math.toIntExact(issueService.countUnresolved());
        return new Report(batchNo, dryRun, tables, unresolved);
    }

    /**
     * 只跑指定的几张表（调试与局部重跑用），仍按依赖顺序执行。
     */
    public Report runTables(List<LegacyTable> targets, String batchNo, boolean dryRun) {
        List<TableReport> tables = new ArrayList<>();
        MigrationContext ctx = new MigrationContext(batchNo, dryRun);
        for (LegacyTable table : orderedTables()) {
            if (targets.contains(table)) {
                tables.add(runTable(table, ctx, dryRun));
            }
        }
        int unresolved = dryRun ? 0 : Math.toIntExact(issueService.countUnresolved());
        return new Report(batchNo, dryRun, tables, unresolved);
    }

    /**
     * 表按依赖拓扑排序：没有前置的表先跑。
     */
    public List<LegacyTable> orderedTables() {
        List<LegacyTable> ordered = new ArrayList<>();
        List<LegacyTable> remaining = new ArrayList<>(List.of(LegacyTable.values()));
        while (!remaining.isEmpty()) {
            LegacyTable next = null;
            for (LegacyTable candidate : remaining) {
                boolean ready = java.util.Arrays.stream(candidate.getPrerequisites()).allMatch(ordered::contains);
                if (ready) {
                    next = candidate;
                    break;
                }
            }
            if (next == null) {
                // 依赖成环：宁可报错也不按任意顺序硬跑（乱序会把关联解析成失效关联）
                throw new IllegalStateException("旧表依赖出现环，剩余：" + remaining);
            }
            ordered.add(next);
            remaining.remove(next);
        }
        return ordered;
    }

    /**
     * 迁移一张表。
     *
     * <p><b>上下文按批次共享，不是按表新建</b>：里程碑要挂项目、事项要挂项目与人员，
     * 这些解析结果必须在同一批次内跨表传递。早期实现在这里每张表都新建一个上下文，
     * 结果除项目外的表全部「看不到」前一张表解析出的主键，链接全被误记为失效关联。
     */
    private TableReport runTable(LegacyTable table, MigrationContext ctx, boolean dryRun) {
        List<LegacyRecord> records = sampleSource.load(table);
        ForayLegacyMigrator.Statistics stats = migrator.migrateTable(table, records, ctx, dryRun);
        if (!dryRun) {
            // issue 与批次统计都在事务外落库（recordBatch 里先写 issue 再写批次行）：
            // 业务行回滚了，「这条数据有问题」这个事实也要留下
            migrator.recordBatch(table, ctx, stats);
        }
        log.info("[runTable][{}] 旧记录 {} 条，成功 {} 条，失败 {} 条，{} {} 行 → {} 行",
                table.getLegacyTable(), stats.sourceCount(), stats.successCount(), stats.failedCount(),
                table.getTargetTable(), stats.beforeRows(), stats.afterRows());
        return new TableReport(table, stats.sourceCount(), stats.successCount(), stats.failedCount(),
                stats.beforeRows(), stats.afterRows(), migrator.issueCountOf(table, ctx));
    }

    /**
     * 迁移报告（接口与文档同一口径）。
     *
     * @param batchNo    批次号
     * @param dryRun     是否空跑
     * @param tables     各表统计
     * @param unresolved 未解决的人工确认条目数（空跑恒为 0）
     */
    public record Report(String batchNo, boolean dryRun, List<TableReport> tables, int unresolved) {
    }

    /**
     * 单表报告。
     */
    public record TableReport(LegacyTable table, int sourceCount, int successCount, int failedCount,
                              long beforeRows, long afterRows, int issueCount) {
    }

}