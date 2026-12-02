package cn.iocoder.yudao.module.foray.procurement.dal.mysql.application;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;


/**
 * 采购申请 Mapper
 *
 * 所有状态流转都用「条件 UPDATE」实现：只有当前状态/实例号满足预期时才更新成功，
 * 重复的回调（重放）会得到 0 行更新，从而天然幂等。
 *
 * @author foray
 */
@Mapper
public interface ProcurementApplicationMapper extends BaseMapperX<ProcurementApplicationDO> {

    default ProcurementApplicationDO selectByApplicationNo(String applicationNo) {
        return selectOne(ProcurementApplicationDO::getApplicationNo, applicationNo);
    }

    default ProcurementApplicationDO selectByProcessInstanceId(String processInstanceId) {
        return selectOne(ProcurementApplicationDO::getProcessInstanceId, processInstanceId);
    }

    default PageResult<ProcurementApplicationDO> selectPage(ProcurementApplicationPageReqVO reqVO, Long startUserIdChannel) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ProcurementApplicationDO>()
                .eqIfPresent(ProcurementApplicationDO::getApplicationNo, reqVO.getApplicationNo())
                .eqIfPresent(ProcurementApplicationDO::getSeason, reqVO.getSeason())
                .eqIfPresent(ProcurementApplicationDO::getCategory1, reqVO.getCategory1())
                .eqIfPresent(ProcurementApplicationDO::getBusinessStatus, reqVO.getBusinessStatus())
                .eqIfPresent(ProcurementApplicationDO::getStartUserId, startUserIdChannel)
                .betweenIfPresent(ProcurementApplicationDO::getCreateTime, reqVO.getCreateTime())
                .orderByDesc(ProcurementApplicationDO::getId));
    }

    /**
     * 占用流程实例编号（提交审批前的防重复提交闸门）
     *
     * 只有「当前没有流程实例号」时才允许占位；占位值先写哨兵，避免并发提交各自发起一个 BPM 流程。
     *
     * @return 影响行数，1 表示占位成功，0 表示已经有人先占了
     */
    default int updateProcessInstanceIdIfAbsent(Long id, String processInstanceId) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .isNull(ProcurementApplicationDO::getProcessInstanceId));
    }

    /**
     * 回填真实流程实例编号（占位成功后调用）
     */
    default int updateProcessInstanceId(Long id, String placeholder, String processInstanceId) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, placeholder));
    }

    /**
     * 清空流程实例编号（撤销占位中的单据后允许用户再次发起）
     *
     * 注意：MyBatis-Plus 的 {@code set(column, null)} 默认会被忽略（更新策略 NOT_NULL），这里用 {@code setSql} 显式置 NULL。
     */
    default int updateProcessInstanceIdToNull(Long id, String processInstanceId,
                                              Integer businessStatus) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .setSql("process_instance_id = NULL")
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId));
    }

    /**
     * 审批结果回写（幂等）：仅当实例号匹配且业务状态仍在审批中时才生效
     *
     * @param id                申请编号
     * @param processInstanceId BPM 事件里的流程实例编号
     * @param businessStatus    目标业务状态
     * @param reason            终结原因，可空
     * @return 影响行数，0 表示已被处理过（重放）或实例号不匹配
     */
    default int updateBusinessStatusByProcessInstance(Long id, String processInstanceId,
                                                     Integer businessStatus, String reason) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .set(reason != null, ProcurementApplicationDO::getReason, reason)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .in(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                        ProcurementBusinessStatusEnum.APPROVING.getStatus()));
    }

    /**
     * SUBMITTED → APPROVING（收到 RUNNING 事件时把申请推进为审批中）
     *
     * <p><b>必须同时匹配流程实例号</b>：撤销后重新提交会换一个新的实例号，
     * 若只按 {@code id + business_status} 更新，旧实例迟到的 RUNNING 事件会把新单据推成 APPROVING。
     * 与 {@link #updateBusinessStatusByProcessInstance} 的条件保持同一口径。
     *
     * @param id                申请编号
     * @param processInstanceId BPM 事件里的流程实例编号
     * @param expectedStatus    期望的当前状态
     * @param businessStatus    目标状态
     * @return 影响行数，0 表示状态不符或实例号不匹配
     */
    default int updateBusinessStatusIfCurrent(Long id, String processInstanceId,
                                              Integer expectedStatus, Integer businessStatus) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus, businessStatus)
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getProcessInstanceId, processInstanceId)
                .eq(ProcurementApplicationDO::getBusinessStatus, expectedStatus));
    }

    /**
     * 主动取消：仅当实例号匹配且仍在审批中时，改为 CANCELLED 并保留实例号以便回溯
     */
    default int updateCancelled(Long id, String processInstanceId, String reason) {
        return updateBusinessStatusByProcessInstance(id, processInstanceId,
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), reason);
    }

    /**
     * 完成采购（APPROVED → PURCHASED）
     */
    default int updatePurchased(Long id) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.PURCHASED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .eq(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.APPROVED.getStatus()));
    }

    /**
     * 关闭（APPROVED / PURCHASED → CLOSED）
     */
    default int updateClosed(Long id) {
        return update(null, new LambdaUpdateWrapper<ProcurementApplicationDO>()
                .set(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.CLOSED.getStatus())
                .eq(ProcurementApplicationDO::getId, id)
                .in(ProcurementApplicationDO::getBusinessStatus,
                        ProcurementBusinessStatusEnum.APPROVED.getStatus(),
                        ProcurementBusinessStatusEnum.PURCHASED.getStatus()));
    }

}