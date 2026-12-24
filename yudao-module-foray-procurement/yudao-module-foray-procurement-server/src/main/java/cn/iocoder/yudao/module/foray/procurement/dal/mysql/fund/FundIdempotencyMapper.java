package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundIdempotencyDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FundIdempotencyMapper extends BaseMapperX<FundIdempotencyDO> {

    @Select("SELECT * FROM foray_procurement_fund_idempotency WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    FundIdempotencyDO selectByIdAndTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);
}
