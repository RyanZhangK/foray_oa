package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 采购申请组别 Mapper。
 */
@Mapper
public interface ForayProcurementGroupMapper extends BaseMapperX<ForayProcurementGroupDO> {

    /**
     * 按采购单取申请组别。
     */
    default List<ForayProcurementGroupDO> selectListByProcurementId(Long procurementId) {
        return selectList(new LambdaQueryWrapper<ForayProcurementGroupDO>()
                .eq(ForayProcurementGroupDO::getProcurementId, procurementId)
                .orderByAsc(ForayProcurementGroupDO::getDeptId));
    }

    /**
     * 批量按采购单编号取组别（列表页一次查完，避免 N+1）。
     */
    default List<ForayProcurementGroupDO> selectListByProcurementIds(Collection<Long> procurementIds) {
        if (procurementIds == null || procurementIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayProcurementGroupDO>()
                .in(ForayProcurementGroupDO::getProcurementId, procurementIds)
                .orderByAsc(ForayProcurementGroupDO::getDeptId));
    }

    /**
     * 删除某采购单的全部组别（逻辑删除；更新组别时整体重建）。
     */
    default int deleteByProcurementId(Long procurementId) {
        return delete(new LambdaQueryWrapper<ForayProcurementGroupDO>()
                .eq(ForayProcurementGroupDO::getProcurementId, procurementId));
    }

}
