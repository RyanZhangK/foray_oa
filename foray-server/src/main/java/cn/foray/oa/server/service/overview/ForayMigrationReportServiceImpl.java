package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationReportRespVO;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationBatchDO;
import cn.foray.oa.server.dal.dataobject.migration.ForayLegacyIdMapDO;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.foray.oa.server.dal.mysql.migration.ForayLegacyIdMapMapper;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationBatchMapper;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 迁移报告实现：只读三张账本表。
 *
 * <p>「收口」的判据写死在 {@link #build} 里，全项目只有这一处：
 * 表级行数守恒 **且** 未解决条目为 0。
 * 出口条件（plan.md 阶段 4）说的是「迁移后差异清单为空或已逐条签认」，
 * 落到账本上就是 {@code unresolved = 0}——签认动作就是把 issue 标成 resolved，
 * 所以不需要第二个开关。
 */
@Slf4j
@Service
public class ForayMigrationReportServiceImpl implements ForayMigrationReportService {

    /**
     * 报告里最多列多少条未解决明细。质量接口负责完整清单，报告只给「一眼看过去有什么」。
     */
    private static final int ISSUE_PREVIEW_LIMIT = 50;

    @Resource
    private ForayMigrationBatchMapper batchMapper;

    @Resource
    private ForayLegacyIdMapMapper legacyIdMapMapper;

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    @Override
    public ForayMigrationReportRespVO getLatestReport() {
        return getReport(batchMapper.selectLatestBatchNo());
    }

    @Override
    public ForayMigrationReportRespVO getReport(String batchNo) {
        if (batchNo == null || batchNo.isEmpty()) {
            return emptyReport();
        }
        List<ForayMigrationBatchDO> rows = batchMapper.selectListByBatch(batchNo);
        if (rows.isEmpty()) {
            return emptyReport();
        }
        return build(batchNo, rows);
    }

    private ForayMigrationReportRespVO build(String batchNo, List<ForayMigrationBatchDO> rows) {
        ForayMigrationReportRespVO resp = new ForayMigrationReportRespVO();
        resp.setBatchNo(batchNo);

        List<ForayMigrationReportRespVO.TableReport> tables = new ArrayList<>(rows.size());
        int failedTotal = 0;
        for (ForayMigrationBatchDO row : rows) {
            ForayMigrationReportRespVO.TableReport table = new ForayMigrationReportRespVO.TableReport();
            table.setLegacyTable(row.getLegacyTable());
            table.setLegacyTableLabel(labelOf(row.getLegacyTable()));
            table.setTargetTable(TableTargets.targetOf(row.getLegacyTable(), row.getTargetTable()));
            table.setSourceCount(nz(row.getSourceCount()));
            table.setSuccessCount(nz(row.getSuccessCount()));
            table.setFailedCount(nz(row.getSourceCount()) - nz(row.getSuccessCount()) - nz(row.getDroppedCount()));
            table.setDroppedCount(nz(row.getDroppedCount()));
            table.setInsertedCount(nz(row.getInsertedCount()));
            table.setUpdatedCount(nz(row.getUpdatedCount()));
            table.setIssueCount(nz(row.getIssueCount()));
            table.setBeforeRows(row.getBeforeRows());
            table.setAfterRows(row.getAfterRows());
            table.setConserved(nz(row.getSuccessCount()) + nz(row.getDroppedCount()) == nz(row.getSourceCount()));
            table.setStatus(row.getStatus());
            table.setStartedAt(row.getStartedAt());
            table.setFinishedAt(row.getFinishedAt());
            tables.add(table);
            if (table.getFailedCount() > 0) {
                failedTotal += table.getFailedCount();
            }
        }
        resp.setTables(tables);

        // 「已映射」按<b>全部批次</b>统计，不按本批次：重跑同一份样本时，旧记录命中的是
        // 上一批留下的映射行（batch_no 保持首次登记值，这是幂等的关键），
        // 只数本批次会把 21 条映射读成 0 条。这里要回答的问题是
        // 「库里当前有多少条旧记录能对上目标行」，而不是「这一轮新登记了几条」。
        long mappedRows = legacyIdMapMapper.countAll();

        long unresolved = issueMapper.countUnresolved();
        resp.setUnresolvedIssues(unresolved);
        resp.setMappedRows(mappedRows);
        // 失败行的口径必须是「源条数 - 成功条数」，而不是去数某个字段。
        //
        // 实测踩到的坑：原来只累加 failedCount，而落库时 droppedCount 与 failedCount
        // 被赋成了同一个数（ForayLegacyMigrator#recordBatch），于是 4 条被丢弃的花名册/值日记录
        // 在 failedCount 上是 0、在 droppedCount 上是 4。闸门因此判绿，
        // 而计划阶段 4 的出口条件是「差异清单为空」——被丢弃的记录也是差异。
        //
        // 用恒等式 sources - success 来数：无论下游哪个计数器被写错，只要
        // 「进 5 条、成 2 条」，差就是 3，藏不住。
        long failedRows = 0L;
        long droppedRows = 0L;
        for (ForayMigrationReportRespVO.TableReport table : tables) {
            int source = table.getSourceCount() == null ? 0 : table.getSourceCount();
            int success = table.getSuccessCount() == null ? 0 : table.getSuccessCount();
            failedRows += Math.max(0, source - success);
            droppedRows += table.getDroppedCount() == null ? 0 : table.getDroppedCount();
        }
        resp.setFailedRows(failedRows);
        resp.setSettled(failedRows == 0 && unresolved == 0);

        List<ForayMigrationIssueDO> issues = issueMapper.selectRecentUnresolvedList(ISSUE_PREVIEW_LIMIT);
        List<ForayMigrationReportRespVO.IssueRow> issueRows = new ArrayList<>(issues.size());
        for (ForayMigrationIssueDO issue : issues) {
            ForayMigrationReportRespVO.IssueRow row = new ForayMigrationReportRespVO.IssueRow();
            row.setLegacyTable(issue.getLegacyTable());
            row.setLegacyId(issue.getLegacyId());
            row.setKind(issue.getKind());
            row.setDetail(issue.getDetail());
            issueRows.add(row);
        }
        resp.setIssues(issueRows);
        resp.setSampledAt(System.currentTimeMillis());
        return resp;
    }

    private static ForayMigrationReportRespVO emptyReport() {
        ForayMigrationReportRespVO resp = new ForayMigrationReportRespVO();
        resp.setBatchNo(null);
        resp.setSettled(false);
        resp.setUnresolvedIssues(0L);
        resp.setMappedRows(0L);
        resp.setFailedRows(0L);
        resp.setTables(List.of());
        resp.setIssues(List.of());
        resp.setSampledAt(System.currentTimeMillis());
        return resp;
    }

    private static List<String> legacyTables() {
        List<String> names = new ArrayList<>();
        for (LegacyTable table : LegacyTable.values()) {
            names.add(table.getLegacyTable());
        }
        return names;
    }

    private static String labelOf(String legacyTable) {
        for (LegacyTable table : LegacyTable.values()) {
            if (table.getLegacyTable().equals(legacyTable)) {
                return table.getLabel();
            }
        }
        return legacyTable;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 旧表名到目标表名的兜底映射：批次行里已经写了 target_table，
     * 只有历史批次缺列时才回落到枚举定义。
     */
    private static final class TableTargets {

        private TableTargets() {
        }

        static String targetOf(String legacyTable, String fallback) {
            if (fallback != null && !fallback.isEmpty()) {
                return fallback;
            }
            for (LegacyTable table : LegacyTable.values()) {
                if (table.getLegacyTable().equals(legacyTable)) {
                    return table.getTargetTable();
                }
            }
            return legacyTable;
        }
    }

}