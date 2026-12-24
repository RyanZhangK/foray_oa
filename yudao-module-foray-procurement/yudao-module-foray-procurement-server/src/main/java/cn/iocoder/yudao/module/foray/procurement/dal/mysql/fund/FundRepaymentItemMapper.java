package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRepaymentItemDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundRepaymentItemMapper extends BaseMapperX<FundRepaymentItemDO> {

    @Select("SELECT * FROM foray_procurement_repayment_item WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 FOR UPDATE")
    FundRepaymentItemDO selectByIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Select("SELECT * FROM foray_procurement_repayment_item WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundRepaymentItemDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
