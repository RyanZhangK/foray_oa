package cn.foray.oa.server.dal.mysql.migration;

import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 迁移问题清单 Mapper（表 {@code foray_migration_issue}）。
 *
 * <p>所有读接口都围绕两件事：按批次/表排查（运维视角），以及数未解决条数（收口视角）。
 * 未解决条数为 0 是 plan.md 阶段 4 的出口条件，因此 {@link #countUnresolved()} 单独给出，
 * 不走通用分页。
 */
@Mapper
public interface ForayMigrationIssueMapper extends BaseMapperX<ForayMigrationIssueDO> {

    /**
     * 按旧表与旧 id 取已登记的问题，避免重复跑迁移时把同一条问题插两遍。
     */
    default List<ForayMigrationIssueDO> selectListByLegacy(String legacyTable, String legacyId) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getLegacyTable, legacyTable)
                .eq(ForayMigrationIssueDO::getLegacyId, legacyId)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 按问题类型取未解决清单（人员待确认、失效关联等人工处理队列）。
     */
    default List<ForayMigrationIssueDO> selectUnresolvedByKind(String kind) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getKind, kind)
                .eq(ForayMigrationIssueDO::getResolved, false)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 按批次取全部问题。
     */
    default List<ForayMigrationIssueDO> selectListByBatch(String batchNo) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getBatchNo, batchNo)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 按类型统计条数，供迁移校验报告与数据质量接口使用。
     */
    default List<ForayMigrationIssueDO> selectListByKinds(Collection<String> kinds) {
        if (kinds == null || kinds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .in(ForayMigrationIssueDO::getKind, kinds)
                .orderByAsc(ForayMigrationIssueDO::getKind)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 全部未解决的问题，按 kind 排。
     *
     * <p>单独给一个方法而不是让调用方传 null：{@link #selectListByKinds} 对空集合返回
     * {@code List.of()}（空集合绝不退化成「查全部」——阶段 2 踩过空集合把全表查出来的事故），
     * 而质量页恰恰要「不过滤 kind」。两个意图必须用不同的 API 名区分开。
     */
    default List<ForayMigrationIssueDO> selectUnresolvedList() {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getResolved, false)
                .orderByAsc(ForayMigrationIssueDO::getKind)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 某张旧表上登记过的全部问题（含已解决），用于批次收口前的一次性写入。
     */
    default List<ForayMigrationIssueDO> selectListByLegacyTable(String legacyTable) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getLegacyTable, legacyTable)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 未解决的问题条数——迁移收口的唯一判据。
     */
    /**
     * 某张旧表上未解决的问题，按旧 id 分组返回——供迁移器判断「本轮哪些问题已经消失」。
     */
    default List<ForayMigrationIssueDO> selectListUnresolvedByTable(String legacyTable) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getLegacyTable, legacyTable)
                .eq(ForayMigrationIssueDO::getResolved, false)
                .orderByAsc(ForayMigrationIssueDO::getId));
    }

    /**
     * 已签认的条目（按编号倒序），供质量页显示「签了哪些」。
     *
     * <p>不与未解决清单合并成一个接口：签认是把条目从收口清单里**移走**的动作，
     * 两边时效性不同——未解决的是「还要不要处理」，每次刷新都在看；
     * 已签认的是「处理过什么」，属于留痕查阅。
     */
    default List<ForayMigrationIssueDO> selectResolvedList() {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getResolved, true)
                .orderByDesc(ForayMigrationIssueDO::getId));
    }

    default long countResolved() {
        return selectCount(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getResolved, true));
    }

    default long countUnresolved() {
        return selectCount(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getResolved, false));
    }

    /**
     * 某张旧表上未解决的问题条数（批次行的 issue_count 口径）。
     */
    default long countUnresolvedByTable(String legacyTable) {
        return selectCount(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getLegacyTable, legacyTable)
                .eq(ForayMigrationIssueDO::getResolved, false));
    }

    /**
     * 取最近登记的问题行（按 id 倒序），供给迁移报告列出「这一轮发现了什么」。
     *
     * <p>为什么不按 {@code batch_no} 过滤：issue 的 {@code batch_no} 记的是「最后一次出现它的批次」，
     * 人工确认过的条目在后续批次里不会重现、{@code batch_no} 就停留在旧值；
     * 报告要的是「当前仍未解决的全部条目 + 最近这轮的明细」，两者都从「未解决」这条主线上取。
     */
    default List<ForayMigrationIssueDO> selectRecentUnresolvedList(int limit) {
        return selectList(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getResolved, false)
                .orderByDesc(ForayMigrationIssueDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /**
     * 某个旧 id 上是否已经登记过同类型问题（重复跑迁移时用它对账，不再重复插）。
     */
    default ForayMigrationIssueDO selectOneByKind(String legacyTable, String legacyId, String kind) {
        return selectOne(new LambdaQueryWrapper<ForayMigrationIssueDO>()
                .eq(ForayMigrationIssueDO::getLegacyTable, legacyTable)
                .eq(ForayMigrationIssueDO::getLegacyId, legacyId)
                .eq(ForayMigrationIssueDO::getKind, kind)
                .last("LIMIT 1"));
    }

}