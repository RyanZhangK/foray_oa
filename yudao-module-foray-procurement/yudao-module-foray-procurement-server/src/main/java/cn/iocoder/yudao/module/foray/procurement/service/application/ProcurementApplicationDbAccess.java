package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 采购申请的「条件更新」访问层。
 *
 * 把带状态前置条件的 UPDATE 集中在这里，Service 只表达业务意图，
 * 避免各处手写 LambdaUpdateWrapper 时漏掉 {@code eq(business_status, ...)} 而破坏幂等。
 *
 * @author foray
 */
@Component
public class ProcurementApplicationDbAccess {

    @Resource
    private ProcurementApplicationMapper applicationMapper;

    /**
     * 占用流程实例号：仅当 process_instance_id 为空时成功，并把状态推进到 SUBMITTED
     *
     * @return true = 本次占用成功，false = 已被其它请求占用
     */
    public boolean occupyProcessInstanceId(Long id, String placeholder) {
        return applicationMapper.updateProcessInstanceIdIfAbsent(id, placeholder) > 0;
    }

    /**
     * 回填真实流程实例号
     */
    public boolean fillProcessInstanceId(Long id, String placeholder, String processInstanceId) {
        return applicationMapper.updateProcessInstanceId(id, placeholder, processInstanceId) > 0;
    }

    /**
     * 发起失败后的兜底：占位回滚为空
     */
    public boolean clearProcessInstanceId(Long id, String placeholder) {
        return applicationMapper.updateProcessInstanceIdToNull(id, placeholder,
                cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum.DRAFT.getStatus()) > 0;
    }

    /**
     * BPM 回调回写业务状态（幂等）
     *
     * @return true = 本次真正推进了状态，false = 重放或实例号不匹配
     */
    public boolean updateStatusByProcessInstance(Long id, String processInstanceId, Integer businessStatus,
                                                 String reason) {
        return applicationMapper.updateBusinessStatusByProcessInstance(id, processInstanceId, businessStatus, reason) > 0;
    }

    /**
     * 仅允许从 SUBMITTED 推进到 APPROVING 的回写
     */
    public boolean markApproving(Long id, String processInstanceId) {
        ProcurementApplicationDO application = applicationMapper.selectById(id);
        if (application == null || !processInstanceId.equals(application.getProcessInstanceId())) {
            return false;
        }
        return applicationMapper.updateBusinessStatusIfCurrent(id,
                cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum.APPROVING.getStatus()) > 0;
    }

}