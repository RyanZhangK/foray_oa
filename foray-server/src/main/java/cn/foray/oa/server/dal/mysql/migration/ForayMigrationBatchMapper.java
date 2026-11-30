package cn.foray.oa.server.dal.mysql.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationBatchDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 迁移批次 Mapper（表 {@code foray_migration_batch}）。
 *
 * <p>{@code (batch_no, legacy_table)} 唯一，所以「同一批次同一张表」只有一行：
 * 断点重跑同一批次时更新这一行而不是再插一条，批次历史才不会被切成碎片。
 */
@Mapper
public interface ForayMigrationBatchMapper extends BaseMapperX<ForayMigrationBatchDO> {

    /**
     * 取某批次某张表的批次行；不存在返回 {@code null}。
     */
    default ForayMigrationBatchDO selectByBatchAndTable(String batchNo, String legacyTable) {
        return selectOne(new LambdaQueryWrapper<ForayMigrationBatchDO>()
                .eq(ForayMigrationBatchDO::getBatchNo, batchNo)
                .eq(ForayMigrationBatchDO::getLegacyTable, legacyTable));
    }

    /**
     * 取某批次的全部批次行，按开始时间排。
     */
    default List<ForayMigrationBatchDO> selectListByBatch(String batchNo) {
        return selectList(new LambdaQueryWrapper<ForayMigrationBatchDO>()
                .eq(ForayMigrationBatchDO::getBatchNo, batchNo)
                .orderByAsc(ForayMigrationBatchDO::getStartedAt)
                .orderByAsc(ForayMigrationBatchDO::getId));
    }

    /**
     * 取最新一个批次号；没有任何批次时返回 {@code null}。
     *
     * <p>不能直接用 {@link #selectRecentList} 取第一行的 {@code batch_no} 再逐行比对：
     * 同一批次的每个表各占一行，按 started_at 排序后同一批次的若干行次序不稳定，
     * 只有「先取批次号、再取该批次全部行」才能保证报告不缺表。
     */
    default String selectLatestBatchNo() {
        List<ForayMigrationBatchDO> rows = selectRecentList(1);
        return rows.isEmpty() ? null : rows.get(0).getBatchNo();
    }

    /**
     * 统计某批次中「成功 + 跳过」不等于源记录数的表数量，用于报告的行数守恒结论。
     *
     * <p>NULL 一律当 0 处理：迁移被中途打断时 {@code dropped_count} 可能还没写，
     * 直接 {@code <>} 会把 NULL 判成「不守恒」或「守恒」两种相反的假象。
     */
    default int countUnbalancedTables(String batchNo) {
        if (batchNo == null || batchNo.isEmpty()) {
            return 0;
        }
        List<ForayMigrationBatchDO> rows = selectListByBatch(batchNo);
        int unbalanced = 0;
        for (ForayMigrationBatchDO row : rows) {
            int source = row.getSourceCount() == null ? 0 : row.getSourceCount();
            int success = row.getSuccessCount() == null ? 0 : row.getSuccessCount();
            int dropped = row.getDroppedCount() == null ? 0 : row.getDroppedCount();
            if (success + dropped != source) {
                unbalanced++;
            }
        }
        return unbalanced;
    }

    /**
     * 最近的批次，供迁移报告接口列出「哪几轮跑过」。
     */
    default List<ForayMigrationBatchDO> selectRecentList(int limit) {
        return selectList(new LambdaQueryWrapper<ForayMigrationBatchDO>()
                .orderByDesc(ForayMigrationBatchDO::getStartedAt)
                .orderByDesc(ForayMigrationBatchDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

}