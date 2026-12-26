package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundVoucherDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundVoucherMapper extends BaseMapperX<FundVoucherDO> {

    @Select("SELECT * FROM foray_procurement_fund_voucher WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundVoucherDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
