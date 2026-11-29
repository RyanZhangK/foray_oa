package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 采购单 Mapper。
 *
 * <p>分页的组过滤口径与事项 / 项目完全一致：主责组（{@code foray_procurement_group.dept_id}）
 * 命中即可见；组员还能看到本组参与的申请。过滤条件整体包在 {@code and(...)} 里，
 * 空部门集合时用 {@code 1 = 0} 兜底，**绝不能退化成查全部**。
 */
@Mapper
public interface ForayProcurementMapper extends BaseMapperX<ForayProcurementDO> {

    /**
     * 按可见范围分页。
     *
     * <p>{@code reqVO.getVisibleDeptIds() == null} 表示全量可见（站长 / 维护员），不加组条件；
     * 否则只返回主责组落在可见集合里的采购单。
     *
     * @param reqVO 分页条件，可见部门由服务层填充
     * @return 分页结果
     */
    default PageResult<ForayProcurementDO> selectPage(ForayProcurementPageReqVO reqVO) {
        LambdaQueryWrapper<ForayProcurementDO> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(reqVO.getName() != null && !reqVO.getName().isEmpty(),
                        ForayProcurementDO::getName, reqVO.getName())
                .eq(reqVO.getSeason() != null && !reqVO.getSeason().isEmpty(),
                        ForayProcurementDO::getSeason, reqVO.getSeason())
                .eq(reqVO.getCategory1() != null && !reqVO.getCategory1().isEmpty(),
                        ForayProcurementDO::getCategory1, reqVO.getCategory1())
                .eq(reqVO.getPurchased() != null, ForayProcurementDO::getPurchased, reqVO.getPurchased())
                .eq(reqVO.getInvoiceDone() != null, ForayProcurementDO::getInvoiceDone, reqVO.getInvoiceDone());
        List<Long> visibleDeptIds = reqVO.getVisibleDeptIds();
        if (visibleDeptIds != null) {
            // 组员视角：本组主责（foray_procurement_group 命中）∪ 本组参与的申请。
            // 整段包在 and(...) 里，与外层的 keyword / season 等筛选是并联关系，
            // 否则会退化成「命中任一筛选即可见」。空集合用 1 = 0 兜底，不能查全部。
            wrapper.and(inner -> {
                if (visibleDeptIds.isEmpty()) {
                    inner.apply("1 = 0");
                    return;
                }
                inner.inSql(ForayProcurementDO::getId,
                        "SELECT procurement_id FROM foray_procurement_group WHERE deleted = 0 AND dept_id IN ("
                                + joinIds(visibleDeptIds) + ")");
            });
        }
        wrapper.orderByDesc(ForayProcurementDO::getId);
        return selectPage(reqVO, wrapper);
    }

    /**
     * 按编号精确查（编号有唯一索引）。
     */
    default ForayProcurementDO selectByCode(String code) {
        return selectOne(ForayProcurementDO::getCode, code);
    }

    /**
     * 按编号集合批量查。
     */
    default List<ForayProcurementDO> selectListByIds(Collection<Long> ids) {
        return selectBatchIds(ids);
    }

    /**
     * 把编号集合拼成 SQL 的 {@code IN (1,2,3)} 片段。
     *
     * <p>只接受 {@link Long}：这些值来自 {@code system_dept.id} 与库内主键，
     * 不经过任何用户输入，因此没有注入面；用 {@code inSql} 而不是 {@code in(...)}
     * 是为了让子查询只走一次 {@code foray_procurement_group} 的索引扫描，
     * 而不是先查一遍 id 列表再 IN 回来。
     */
    private static String joinIds(Collection<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id.longValue());
        }
        return sb.toString();
    }

}