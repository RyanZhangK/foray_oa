package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementApproveLogDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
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

    /**
     * 批量取审批日志（列表页推导「已通过 / 已退回 / 待批」三态时用，避免 N+1）。
     *
     * <p>整体按操作时间倒序返回，调用方取每个采购单的第一条即为「最近一次结论」。
     *
     * @param procurementIds 采购单编号集合
     * @return 审批日志，新的在前
     */
    default List<ForayProcurementApproveLogDO> selectListByProcurementIds(Collection<Long> procurementIds) {
        if (procurementIds == null || procurementIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayProcurementApproveLogDO>()
                .in(ForayProcurementApproveLogDO::getProcurementId, procurementIds)
                .orderByDesc(ForayProcurementApproveLogDO::getOperateTime)
                .orderByDesc(ForayProcurementApproveLogDO::getId));
    }

}
