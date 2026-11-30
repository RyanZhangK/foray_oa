package cn.foray.oa.server.dal.mysql.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayLegacyIdMapDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 旧 id 映射 Mapper（表 {@code foray_legacy_id_map}）。
 *
 * <p>写入语义由服务层 {@code LegacyIdMapServiceImpl#register} 负责：先按
 * {@code (legacy_table, legacy_id)} 查一次，命中走 update、未命中走 insert。
 * Mapper 这里<strong>不</strong>提供「插入或更新」的合并方法，
 * 因为「命中时要不要因 checksum 变化拦下来」是业务判断，不该藏在 Mapper 里。
 */
@Mapper
public interface ForayLegacyIdMapMapper extends BaseMapperX<ForayLegacyIdMapDO> {

    /**
     * 按旧表与旧 id 取映射；不存在返回 {@code null}。
     */
    default ForayLegacyIdMapDO selectByLegacy(String legacyTable, String legacyId) {
        return selectOne(new LambdaQueryWrapper<ForayLegacyIdMapDO>()
                .eq(ForayLegacyIdMapDO::getLegacyTable, legacyTable)
                .eq(ForayLegacyIdMapDO::getLegacyId, legacyId));
    }

    /**
     * 按新表与主键反查映射，用于「这条新数据是从哪条旧记录来的」。
     */
    default ForayLegacyIdMapDO selectByTarget(String targetTable, Long targetId) {
        return selectOne(new LambdaQueryWrapper<ForayLegacyIdMapDO>()
                .eq(ForayLegacyIdMapDO::getTargetTable, targetTable)
                .eq(ForayLegacyIdMapDO::getTargetId, targetId));
    }

    /**
     * 批量取某张旧表已登记的旧 id，用于迁移前一次性把「哪些已经迁过」读进内存，避免逐行查询。
     */
    default List<ForayLegacyIdMapDO> selectListByLegacyTable(String legacyTable) {
        return selectList(new LambdaQueryWrapper<ForayLegacyIdMapDO>()
                .eq(ForayLegacyIdMapDO::getLegacyTable, legacyTable)
                .orderByAsc(ForayLegacyIdMapDO::getId));
    }

    /**
     * 按批次号取本次迁移写入的映射，供整批回滚（docs/stage0-id-mapping.md 第 6 节 L1）使用。
     */
    /**
     * 全量映射行数（跨批次）。迁移报告的「已映射」用它：
     * 重跑时旧记录命中的是历史批次留下的映射行，按批次数会读成 0。
     */
    default long countAll() {
        return selectCount(new LambdaQueryWrapper<ForayLegacyIdMapDO>());
    }

    default List<ForayLegacyIdMapDO> selectListByBatch(String batchNo, Collection<String> legacyTables) {
        if (legacyTables == null || legacyTables.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayLegacyIdMapDO>()
                .eq(ForayLegacyIdMapDO::getBatchNo, batchNo)
                .in(ForayLegacyIdMapDO::getLegacyTable, legacyTables)
                .orderByAsc(ForayLegacyIdMapDO::getId));
    }

}