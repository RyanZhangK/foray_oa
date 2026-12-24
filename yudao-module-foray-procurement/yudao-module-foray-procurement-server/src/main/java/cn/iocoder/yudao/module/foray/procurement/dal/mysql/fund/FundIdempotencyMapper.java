package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundIdempotencyDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FundIdempotencyMapper extends BaseMapperX<FundIdempotencyDO> {
}
