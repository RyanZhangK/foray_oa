package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 采购审批日志 Mapper。
 */
@Mapper
public interface ForayProcurementApproveLogMapper extends BaseMapperX<ForayProcurementApproveLogDO> {

    /**
     * 按采购单取审批日志（新的在前）。
     */
    default List<ForayProcurementApproveLogDO> selectListByProcurementId(Long procurementId) {
        return selectList(new LambdaQueryWrapper<ForayProcurementApproveLogDO>()
                .eq(ForayProcurementApproveLogDO::getProcurementId, procurementId)
                .orderByDesc(ForayProcurementApproveLogDO::getOperateTime)
                .orderByDesc(ForayProcurementApproveLogDO::getId));
    }

}
