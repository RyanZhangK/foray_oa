package cn.iocoder.yudao.module.foray.procurement.dal.mysql.application;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 采购申请明细 Mapper
 *
 * @author foray
 */
@Mapper
public interface ProcurementItemMapper extends BaseMapperX<ProcurementItemDO> {

    default List<ProcurementItemDO> selectListByApplicationId(Long applicationId) {
        return selectList(ProcurementItemDO::getApplicationId, applicationId);
    }

    default List<ProcurementItemDO> selectListByApplicationIds(Collection<Long> applicationIds) {
        return selectList(ProcurementItemDO::getApplicationId, applicationIds);
    }

    default int deleteByApplicationId(Long applicationId) {
        return delete(ProcurementItemDO::getApplicationId, applicationId);
    }

}