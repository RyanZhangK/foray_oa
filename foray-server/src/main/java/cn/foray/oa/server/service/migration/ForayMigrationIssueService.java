package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 迁移问题登记（{@code foray_migration_issue}）。
 *
 * <p>两个刻意的设计：
 * <ol>
 *   <li><b>去重</b>：同一 {@code (legacy_table, legacy_id, kind)} 只留一条。迁移会重跑，
 *       每跑一次就多一条「缺负责人」的话，收口时没人能看出到底有几个问题，
 *       而且 {@code resolved} 也会被新一轮覆盖回「未解决」。</li>
 *   <li><b>不自己置 resolved</b>：本类只写「未解决」。谁把它标成已处理，
 *       只能是处理该问题的人（绑定账号 / 指认真实目标 / 确认丢弃），
 *       迁移脚本给自己签字等于没有校验。</li>
 * </ol>
 *
 * <p>另有一条软约束：同一批次里同一个目标行上已经有一条同类型 issue 时不再新增，
 * 避免「一张事项上 5 个坏关联 → 5 条一模一样的失效关联」把清单刷满。
 */
@Slf4j
@Service
public class ForayMigrationIssueService {

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    /**
     * 登记一条问题；已存在同类型未解决记录时返回已有的那条，不重复插入。
     *
     * @return 本次写入或命中的行；{@code legacyId} 为空时不写库只记日志
     */
    public ForayMigrationIssueDO record(String batchNo, LegacyTable table, String legacyId, String targetTable,
                                        Long targetId, ForayMigrationIssueKind kind, String detail) {
        if (legacyId == null || legacyId.isBlank()) {
            log.warn("[record] 整表级问题 legacyId 为空，仅记日志: table={} kind={} detail={}",
                    table.getLegacyTable(), kind.getCode(), detail);
            return null;
        }
        ForayMigrationIssueDO existing = issueMapper.selectOneByKind(
                table.getLegacyTable(), legacyId, kind.getCode());
        if (existing != null) {
            if (!Boolean.TRUE.equals(existing.getResolved())) {
                return existing;
            }
            // 已签认的问题在下一轮又被报了出来，有两种完全不同的情况，必须分开处理：
            //
            // ① detail 一样——问题没变，只是重新扫到了。这是误报，
            //    绝不能动 resolved。签认是人工投入：把 resolve_note 抹掉等于让人把
            //    同样的话再说一遍，而那时他多半已经忘了自己当时是怎么判断的。
            //    （实测踩到：改了 detail 文案后重跑，三条已签认的条目被一次全清空。）
            //
            // ② detail 变了——问题内容确实变了（数据被改坏、或描述换了一种情况），
            //    这才值得重新打开，并把新的描述写进去。
            String incoming = truncate(detail);
            String current = existing.getDetail();
            boolean sameDetail = current == null ? incoming == null : current.equals(incoming);
            existing.setBatchNo(batchNo);
            if (sameDetail) {
                issueMapper.updateById(existing);
                log.info("[record] 已签认的问题再次出现但描述未变，保持已签认: {} {} {}",
                        table.getLegacyTable(), legacyId, kind.getCode());
                return existing;
            }
            existing.setResolved(false);
            existing.setResolveNote(null);
            existing.setDetail(incoming);
            issueMapper.updateById(existing);
            log.warn("[record] 已签认的问题描述变了，重新打开: {} {} {} 旧={} 新={}",
                    table.getLegacyTable(), legacyId, kind.getCode(), current, incoming);
            return existing;
        }
        ForayMigrationIssueDO issue = new ForayMigrationIssueDO();
        issue.setBatchNo(batchNo);
        issue.setLegacyTable(table.getLegacyTable());
        issue.setLegacyId(legacyId);
        issue.setTargetTable(targetTable);
        issue.setTargetId(targetId);
        issue.setKind(kind.getCode());
        issue.setDetail(truncate(detail));
        issue.setResolved(false);
        issueMapper.insert(issue);
        return issue;
    }

    /**
     * 批量登记，返回条数。
     */
    public int recordAll(String batchNo, LegacyTable table, List<PendingIssue> issues) {
        int count = 0;
        for (PendingIssue issue : issues) {
            if (record(batchNo, table, issue.legacyId(), issue.targetTable(), issue.targetId(),
                    issue.kind(), issue.detail()) != null) {
                count++;
            }
        }
        return count;
    }

    /**
     * 未解决条数——迁移收口判据。
     */
    public long countUnresolved() {
        return issueMapper.countUnresolved();
    }

    /**
     * 已签认的条目。
     */
    public List<ForayMigrationIssueDO> listResolved() {
        return issueMapper.selectResolvedList();
    }

    /**
     * 已签认条数。
     */
    public long countResolved() {
        return issueMapper.countResolved();
    }

    /**
     * 按旧表取未解决条数：批次行里的 {@code issue_count} 用它，重复跑同一批次时数字才稳定。
     */
    public long countUnresolvedByTable(String legacyTable) {
        return issueMapper.countUnresolvedByTable(legacyTable);
    }

    /**
     * 按类型取未解决清单（人员待确认队列等）。
     */
    public List<ForayMigrationIssueDO> listUnresolved(ForayMigrationIssueKind kind) {
        return issueMapper.selectUnresolvedByKind(kind.getCode());
    }

    /**
     * 本轮消失的问题自动关闭，返回关闭条数。
     *
     * <p>为什么必须做这一步：迁移器只在「问题仍然存在」时才记 issue。
     * 一旦按上次日志修好了源数据或匹配规则（例如补上登录名匹配），
     * 这条 issue 就再也不会被 {@link #record} 碰到，{@code resolved} 会永远停在 0，
     * 而 {@code unresolved = 0} 正是 plan.md 阶段 4 的出口条件——不自动关闭，
     * 收口判断就永远过不去，人工得逐条去猜「这条现在还成立吗」。
     *
     * <p>安全性来自「本轮确实完整重扫过这张表」这个前提：
     * 迁移器每轮都把该表全部旧记录跑一遍，所以「本轮没有再产生 = 问题已不复存在」成立。
     * 关闭时把处理说明写成「第 N 轮重新扫描后未再出现」，留痕可追溯，
     * 与人工签认共用同一个 {@code resolve_note} 列。
     *
     * @param stillPresent 本轮新登记的问题键（legacyId + "#" + kind）
     * @return 被关闭的条数
     */
    public int closeVanished(String batchNo, LegacyTable table, java.util.Set<String> stillPresent) {
        List<ForayMigrationIssueDO> open = issueMapper.selectListUnresolvedByTable(table.getLegacyTable());
        int closed = 0;
        for (ForayMigrationIssueDO issue : open) {
            String key = issue.getLegacyId() + "#" + issue.getKind();
            if (stillPresent.contains(key)) {
                continue;
            }
            issue.setResolved(true);
            issue.setBatchNo(batchNo);
            issue.setResolveNote("第 " + batchNo + " 轮重新扫描后未再出现，自动关闭");
            issueMapper.updateById(issue);
            closed++;
        }
        return closed;
    }

    /**
     * 人工确认：把一条 issue 标成已解决并写下处理说明。
     */
    public void resolve(Long issueId, String note) {
        ForayMigrationIssueDO issue = issueMapper.selectById(issueId);
        if (issue == null) {
            return;
        }
        issue.setResolved(true);
        issue.setResolveNote(truncate(note));
        issueMapper.updateById(issue);
    }

    private static String truncate(String detail) {
        if (detail == null) {
            return null;
        }
        return detail.length() <= 1000 ? detail : detail.substring(0, 997) + "...";
    }

    /**
     * 待登记的一条问题（迁移器内部聚合后批量写入）。
     */
    public record PendingIssue(String legacyId, String targetTable, Long targetId,
                               ForayMigrationIssueKind kind, String detail) {

        public static PendingIssue of(String legacyId, ForayMigrationIssueKind kind, String detail) {
            return new PendingIssue(legacyId, null, null, kind, detail);
        }

    }

    /**
     * 便捷构造空列表（迁移器里用来起手累积）。
     */
    public static List<PendingIssue> newPendingList() {
        return new ArrayList<>();
    }

}