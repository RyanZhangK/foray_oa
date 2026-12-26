package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundReceivableReturnDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundReceivableReturnMapper extends BaseMapperX<FundReceivableReturnDO> {

    @Select("SELECT * FROM foray_procurement_receivable_return WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 FOR UPDATE")
    FundReceivableReturnDO selectByIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Select("SELECT * FROM foray_procurement_receivable_return WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundReceivableReturnDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
