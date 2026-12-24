package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundReconciliationDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundReconciliationMapper extends BaseMapperX<FundReconciliationDO> {

    @Select("SELECT * FROM foray_procurement_reconciliation WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 FOR UPDATE")
    FundReconciliationDO selectByIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Select("SELECT * FROM foray_procurement_reconciliation WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundReconciliationDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
