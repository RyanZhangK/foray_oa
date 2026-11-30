package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayLegacyIdMapDO;
import cn.foray.oa.server.dal.mysql.migration.ForayLegacyIdMapMapper;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.MIGRATION_BATCH_NO_INVALID;

/**
 * 旧 id 映射登记的**幂等入口**（docs/stage0-id-mapping.md §2）。
 *
 * <p>整条迁移的重复执行安全全靠这里，规则只有三条：
 * <ol>
 *   <li>先按 {@code (legacy_table, legacy_id)} 查一次：命中走 update，未命中才 insert
 *       —— 直接 insert 会在并发或断点重跑时撞唯一键 {@code uk_table_legacy}；</li>
 *   <li>命中且 checksum 与库里一致：什么都不做，只把 {@code batch_no} 更新到最新批次，
 *       这样「这一批导入了哪些记录」始终指向最近一次真实处理；</li>
 *   <li>命中但 checksum 不一致：<b>保留原来的 {@code target_id}</b>，登记
 *       {@code checksum_drift} issue，由人决定以哪一版为准。这里绝不覆盖映射——
 *       覆盖会让新库里的业务行与旧记录彻底失联。</li>
 * </ol>
 *
 * <p>本类刻意不自己开事务：它总是被上层的表级迁移事务包住（一张旧表一个事务），
 * 嵌一层 REQUIRED 只会让排查事务边界更困难。
 */
@Service
public class LegacyIdMapService {

    @Resource
    private ForayLegacyIdMapMapper legacyIdMapMapper;

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    /**
     * 登记一条映射。
     *
     * @param legacyTable 旧表语义键
     * @param legacyId    旧记录 id
     * @param targetTable 新表名
     * @param targetId    新表主键
     * @param batchNo     本批批次号
     * @param checksum    旧记录规范化 JSON 的 sha256
     * @return 本次动作：{@link Outcome#INSERTED} / {@link Outcome#UPDATED} / {@link Outcome#UNCHANGED}
     *         / {@link Outcome#DRIFTED}
     */
    public Outcome register(LegacyTable legacyTable, String legacyId, String targetTable, Long targetId,
                            String batchNo, String checksum) {
        return register(legacyTable.getLegacyTable(), legacyId, targetTable, targetId, batchNo, checksum);
    }

    public Outcome register(String legacyTableCode, String legacyId, String targetTable, Long targetId,
                            String batchNo, String checksum) {
        if (batchNo == null || batchNo.isBlank() || batchNo.length() > 32) {
            throw new ServiceException(MIGRATION_BATCH_NO_INVALID);
        }
        ForayLegacyIdMapDO existing = legacyIdMapMapper.selectByLegacy(legacyTableCode, legacyId);
        if (existing == null) {
            ForayLegacyIdMapDO row = new ForayLegacyIdMapDO();
            row.setLegacyTable(legacyTableCode);
            row.setLegacyId(legacyId);
            row.setTargetTable(targetTable);
            row.setTargetId(targetId);
            row.setBatchNo(batchNo);
            row.setChecksum(checksum);
            legacyIdMapMapper.insert(row);
            return Outcome.INSERTED;
        }
        boolean sameTarget = targetTable.equals(existing.getTargetTable())
                && targetId != null && targetId.equals(existing.getTargetId());
        boolean sameChecksum = checksum != null && checksum.equals(existing.getChecksum());
        if (sameTarget && sameChecksum) {
            return Outcome.UNCHANGED;
        }
        if (!sameChecksum) {
            recordDrift(existing, batchNo, checksum);
            // 漂移时保留原映射与 target_id，只把批次号推进，便于事后知道「这一批又碰到它了」。
            existing.setBatchNo(batchNo);
            legacyIdMapMapper.updateById(existing);
            return Outcome.DRIFTED;
        }
        // checksum 一致但目标变了（例如人工把记录挪到了别的项目下）：以本次为准。
        existing.setTargetTable(targetTable);
        existing.setTargetId(targetId);
        existing.setBatchNo(batchNo);
        legacyIdMapMapper.updateById(existing);
        return Outcome.UPDATED;
    }

    private void recordDrift(ForayLegacyIdMapDO existing, String batchNo, String checksum) {
        if (issueMapper.selectOneByKind(existing.getLegacyTable(), existing.getLegacyId(),
                ForayMigrationIssueKind.CHECKSUM_DRIFT.getCode()) != null) {
            return;
        }
        ForayMigrationIssueDO issue = new ForayMigrationIssueDO();
        issue.setBatchNo(batchNo);
        issue.setLegacyTable(existing.getLegacyTable());
        issue.setLegacyId(existing.getLegacyId());
        issue.setTargetTable(existing.getTargetTable());
        issue.setTargetId(existing.getTargetId());
        issue.setKind(ForayMigrationIssueKind.CHECKSUM_DRIFT.getCode());
        issue.setDetail("旧记录内容与上次迁移时不一致：原 " + shorten(existing.getChecksum())
                + "，本次 " + shorten(checksum) + "。映射保留原目标，请确认以哪一版为准。");
        issue.setResolved(false);
        issueMapper.insert(issue);
    }

    private static String shorten(String checksum) {
        if (checksum == null || checksum.length() < 12) {
            return String.valueOf(checksum);
        }
        return checksum.substring(0, 12);
    }

    /**
     * 取一条已登记的映射，供迁移器把旧项目 id 解析成新项目 id。
     */
    public ForayLegacyIdMapDO find(String legacyTable, String legacyId) {
        return legacyIdMapMapper.selectByLegacy(legacyTable, legacyId);
    }

    /**
     * 本次登记的结果。
     */
    public enum Outcome {
        INSERTED,
        UPDATED,
        UNCHANGED,
        DRIFTED
    }

}