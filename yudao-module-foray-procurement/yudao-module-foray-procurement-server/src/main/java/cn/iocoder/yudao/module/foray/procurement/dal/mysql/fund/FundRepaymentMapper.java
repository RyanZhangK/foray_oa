package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRepaymentDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundRepaymentMapper extends BaseMapperX<FundRepaymentDO> {

    @Select("SELECT * FROM foray_procurement_repayment WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0 FOR UPDATE")
    FundRepaymentDO selectByIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    @Select("SELECT * FROM foray_procurement_repayment WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundRepaymentDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
