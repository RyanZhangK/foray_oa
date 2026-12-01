package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayLegacyIdMapDO;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationBatchDO;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationBatchMapper;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 单张旧表的迁移执行器：一条旧记录 = 一个事务。
 *
 * <p>为什么「一条一事务」而不是「一张表一事务」：
 * <ul>
 *   <li>旧表有脏数据，一条失败不该回滚已经成功的几千条；</li>
 *   <li>断点重跑的前提是「已提交的行已经登记了映射」，一条一提交才能保证两者原子；</li>
 *   <li>迁移是离线批处理，逐条事务的吞吐完全够用（单表最多几千条）。</li>
 * </ul>
 *
 * <p>事务里做三件事，缺一不可：
 * <ol>
 *   <li>调处理器落业务行；</li>
 *   <li>把「旧 record_id → 新主键」登记进 {@code foray_legacy_id_map}（幂等的根）；</li>
 *   <li>把本条旧记录的 checksum 一并写进去（漂移检测的根）。</li>
 * </ol>
 * 问题（issue）刻意<b>不</b>放在这个事务里：即使业务行因为约束冲突回滚，
 * 「这条数据有问题」这条事实也要留下来，否则人工清单会漏项。
 */
@Slf4j
@Service
public class ForayLegacyMigrator {

    @Resource
    private List<MigrationTableHandler> handlers;

    @Resource
    private LegacyIdMapService legacyIdMapService;

    @Resource
    private cn.foray.oa.server.dal.mysql.migration.ForayLegacyIdMapMapper legacyIdMapMapper;

    @Resource
    private ForayMigrationIssueService issueService;

    @Resource
    private ForayMigrationBatchMapper batchMapper;

    @Resource
    private LegacyLookup legacyLookup;

    @Resource
    private TransactionTemplate transactionTemplate;

    /**
     * 找出某张旧表的处理器。
     */
    public MigrationTableHandler handlerOf(LegacyTable table) {
        for (MigrationTableHandler handler : handlers) {
            if (handler.table() == table) {
                return handler;
            }
        }
        throw new IllegalStateException("没有为旧表 " + table.getLegacyTable() + " 注册迁移处理器");
    }

    /**
     * 迁移一张表的全部记录，返回批次统计。
     *
     * @param table    旧表
     * @param records  已读出的旧记录
     * @param ctx      运行上下文（同一批次内跨表共享，人员与项目的解析结果在里面）
     * @param dryRun   空跑：只统计不落库
     */
    public Statistics migrateTable(LegacyTable table, List<LegacyRecord> records, MigrationContext ctx, boolean dryRun) {
        MigrationTableHandler handler = handlerOf(table);
        primeResolved(ctx, table);
        ctx.beginIssues(table.getLegacyTable());
        long before = countRows(table.getTargetTable());
        int source = 0;
        int success = 0;
        int failed = 0;

        for (LegacyRecord record : records) {
            if (record == null || record.getRecordId() == null) {
                continue;
            }
            source++;
            if (!ctx.markHandled(table.getLegacyTable(), record.getRecordId())) {
                // 同一份导出里出现重复 record_id：只迁第一条，其余记清单
                ctx.addIssue(table.getLegacyTable(), record.getRecordId(), table.getTargetTable(), null,
                        ForayMigrationIssueKind.OTHER.getCode(), "同一批次内出现重复的旧记录编号，已跳过");
                continue;
            }
            ctx.countProcessed();
            try {
                if (dryRun) {
                    // 空跑也要走一遍处理器：只有真正执行过字段换算，才能提前发现脏数据
                    handler.migrate(record, ctx);
                    success++;
                    continue;
                }
                Long targetId = transactionTemplate.execute(status -> migrateOne(handler, table, record, ctx));
                if (targetId != null) {
                    success++;
                } else {
                    failed++;
                }
            } catch (RuntimeException ex) {
                failed++;
                log.warn("[migrateTable][{} 的旧记录 {} 迁移失败]", table.getLegacyTable(), record.getRecordId(), ex);
                ctx.addIssue(table.getLegacyTable(), record.getRecordId(), table.getTargetTable(), null,
                        ForayMigrationIssueKind.OTHER.getCode(),
                        "迁移失败：" + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }

        // 空跑也要量行数：真实执行前最想看的就是「现在库里有多少、跑完会变多少」，
        // 把空跑的行数直接置 0 等于把这份信息藏起来
        long after = countRows(table.getTargetTable());
        return new Statistics(table, source, success, failed, before, after);
    }

    /**
     * 事务体内的单条迁移：落库 + 登记映射 + 校验 checksum。
     */
    private Long migrateOne(MigrationTableHandler handler, LegacyTable table, LegacyRecord record,
                            MigrationContext ctx) {
        Long targetId = handler.migrate(record, ctx);
        if (targetId == null) {
            return null;
        }
        legacyIdMapService.register(table.getLegacyTable(), record.getRecordId(), table.getTargetTable(),
                targetId, ctx.getBatchNo(), record.checksum());
        ctx.putResolved(table.getLegacyTable(), record.getRecordId(), targetId);
        return targetId;
    }

    /**
     * 落库一个问题清单批次记录（每张表一条）。
     */
    /**
     * 跨表解析缓存从旧库映射表预热。
     *
     * <p>为什么必须预热：断点重跑（或换批次号重跑）时，项目表这一轮可能全部命中「已存在」分支，
     * 处理器为了通用性没有把复用结果写进上下文，后续的里程碑/日程/事项就会找不到项目，
     * 把一堆正常的关联记成「关联失效」。映射表里明明有答案，重跑时先读出来，
     * 同一份数据跑两遍的结果才一致——这正是「可断点重跑」的定义。
     */
    private void primeResolved(MigrationContext ctx, LegacyTable table) {
        List<ForayLegacyIdMapDO> rows = legacyIdMapMapper.selectListByLegacyTable(table.getLegacyTable());
        for (ForayLegacyIdMapDO row : rows) {
            if (row.getTargetId() != null) {
                ctx.putResolved(table.getLegacyTable(), row.getLegacyId(), row.getTargetId());
            }
        }
    }

    public void recordBatch(LegacyTable table, MigrationContext ctx, Statistics stats) {
        // issue 在事务外的第一步落库：业务行可能整体回滚，「这条数据有问题」这个事实也不能丢
        writeIssues(table, ctx);
        ForayMigrationBatchDO existing = batchMapper.selectByBatchAndTable(ctx.getBatchNo(), table.getLegacyTable());
        ForayMigrationBatchDO row = existing == null ? new ForayMigrationBatchDO() : existing;
        row.setBatchNo(ctx.getBatchNo());
        row.setLegacyTable(table.getLegacyTable());
        row.setTargetTable(table.getTargetTable());
        row.setSourceCount(stats.sourceCount());
        row.setSuccessCount(stats.successCount());
        // dropped_count 存「规则主动丢弃」数，不是 stats.failedCount()：
        // failedCount 是「没成功落库」的总数（丢弃 + 异常），混在一起会让报告层
        // 把本应靠签认关闭的丢弃也当成「失败行」，闸门 batch_rows 因此误报。
        row.setDroppedCount(ctx.droppedCount());
        row.setInsertedCount(ctx.getInsertedCount());
        row.setUpdatedCount(ctx.getReusedCount());
        row.setIssueCount((int) issueService.countUnresolvedByTable(table.getLegacyTable()));
        // 前后行数单独落列：空跑也量（dryRun 只跳过写业务行，不跳过计数），
        // 二次跑时 insertedCount 恒为 0，证明「没重复插入」全靠这一对数字
        row.setBeforeRows(stats.beforeRows());
        row.setAfterRows(stats.afterRows());
        row.setStatus(stats.failedCount() - ctx.droppedCount() == 0 ? 2 : 3);
        row.setDetail("迁移前 " + stats.beforeRows() + " 行，迁移后 " + stats.afterRows() + " 行");
        if (row.getStartedAt() == null) {
            row.setStartedAt(LocalDateTime.now());
        }
        row.setFinishedAt(LocalDateTime.now());
        if (existing == null) {
            batchMapper.insert(row);
        } else {
            batchMapper.updateById(row);
        }
    }

    /**
     * 把上下文里收集的问题一次性写进清单。
     *
     * <p>逐条写会让一次迁移产生上千次 insert，所以先按「同一条旧记录 + 同一类型」去重，
     * 再按 (legacy_table, legacy_id, kind) 查已登记项：已有则跳过（Service 内部处理重开），
     * 没有才插。这样重复跑同一批次不会把清单写成一堆重复行。
     */
    private void writeIssues(LegacyTable table, MigrationContext ctx) {
        // 上下文按批次共享，里面还躺着前面几张表的问题。只写「本表这一轮新增」的那一段：
        // issue 行要挂在自己那张旧表下，重复写还会让清单按表数倍增。
        List<MigrationContext.PendingIssue> pending = ctx.getIssuesSince(table.getLegacyTable());
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (MigrationContext.PendingIssue issue : pending) {
            String key = issue.legacyId() + "#" + issue.kind();
            if (!seen.add(key)) {
                continue;
            }
            issueService.record(ctx.getBatchNo(), table, issue.legacyId(), issue.targetTable(), issue.targetId(),
                    ForayMigrationIssueKind.of(issue.kind()), issue.detail());
        }
        // 本轮完整重扫过这张表，`seen` 就是「现在仍然成立的全部问题」。
        // 旧清单里不在其中的条目已经被修好了（源数据订正或匹配规则补强），
        // 必须自动关闭，否则 unresolved 永远不为 0，阶段 4 的出口条件没有可达成的一天。
        int closed = issueService.closeVanished(ctx.getBatchNo(), table, seen);
        if (closed > 0) {
            log.info("[writeIssues][{}] 本轮 {} 条历史问题未再出现，已自动关闭", table.getLegacyTable(), closed);
        }
    }

    /**
     * 某张旧表这一轮产生的问题条数（报告口径）。
     */
    public int issueCountOf(LegacyTable table, MigrationContext ctx) {
        return ctx.getIssuesSince(table.getLegacyTable()).size();
    }

    private long countRows(String targetTable) {
        // 行数口径统一由 LegacyLookup 提供：迁移报告里的「迁移前/后行数」必须与
        // 校验报告、数据质量接口用同一套 count，否则数字对不上会被当成迁移问题。
        return legacyLookup.countRows(targetTable);
    }

    /**
     * 单表迁移统计。
     *
     * @param table        旧表
     * @param sourceCount  旧记录条数
     * @param successCount 成功落库（含复用）条数
     * @param failedCount  无法落库条数
     * @param beforeRows   迁移前目标表行数
     * @param afterRows    迁移后目标表行数
     */
    public record Statistics(LegacyTable table, int sourceCount, int successCount, int failedCount,
                             long beforeRows, long afterRows) {
    }

}