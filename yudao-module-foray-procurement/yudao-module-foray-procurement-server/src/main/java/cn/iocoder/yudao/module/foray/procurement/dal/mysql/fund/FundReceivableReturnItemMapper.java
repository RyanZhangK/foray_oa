package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundReceivableReturnItemDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundReceivableReturnItemMapper extends BaseMapperX<FundReceivableReturnItemDO> {

    @Select("SELECT * FROM foray_procurement_receivable_return_item WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 FOR UPDATE")
    FundReceivableReturnItemDO selectByIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Select("SELECT * FROM foray_procurement_receivable_return_item WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundReceivableReturnItemDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
