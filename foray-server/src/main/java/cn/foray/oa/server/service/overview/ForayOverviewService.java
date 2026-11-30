package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.overview.vo.ForayOverviewRespVO;

/**
 * 总览 Service：项目 / 事项 / 采购 / 考勤四块的组维度计数。
 *
 * <p>口径纪律：这里的数字必须能由「分页接口拿到同一批数据逐条数出来」复现。
 * 因此四块都只按「主责组落在可见集合里」过滤，与
 * {@code ForayProjectMapper#selectPageForScope} / {@code ForayTaskMapper#selectPage} /
 * {@code ForayProcurementMapper#selectPage} 的可见性判定完全一致；
 * 不引入「协作可见」这种分页接口没有的口径，否则总览与列表页会对不上。
 */
public interface ForayOverviewService {

    /**
     * 按可见组统计；{@code visibleDeptIds} 为 {@code null} 表示全部组可见。
     *
     * @param visibleDeptIds 可见部门集合；空集合表示什么都看不见
     */
    ForayOverviewRespVO getOverview(java.util.List<Long> visibleDeptIds);

}