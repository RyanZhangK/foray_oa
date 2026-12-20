package cn.iocoder.yudao.module.bpm.api.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceQueryRespDTO;
import cn.iocoder.yudao.module.bpm.controller.admin.task.vo.instance.BpmProcessInstanceCancelReqVO;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import cn.iocoder.yudao.framework.common.util.number.NumberUtils;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.task.api.Task;
import cn.iocoder.yudao.module.bpm.service.task.BpmProcessInstanceService;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;
import jakarta.validation.Valid;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * Flowable 流程实例 Api 实现类
 *
 * @author 芋道源码
 * @author jason
 */
@RestController
@Validated
public class BpmProcessInstanceApiImpl implements BpmProcessInstanceApi {

    @Resource
    private BpmProcessInstanceService processInstanceService;

    @Resource
    private BpmTaskService taskService;

    @Override
    public CommonResult<String> createProcessInstance(Long userId, @Valid BpmProcessInstanceCreateReqDTO reqDTO) {
        return success(processInstanceService.createProcessInstance(userId, reqDTO));
    }

    @Override
    public CommonResult<Boolean> cancelProcessInstanceByStartUser(
            Long userId, String processInstanceId, String reason) {
        BpmProcessInstanceCancelReqVO cancelReqVO = new BpmProcessInstanceCancelReqVO();
        cancelReqVO.setId(processInstanceId);
        cancelReqVO.setReason(reason);
        processInstanceService.cancelProcessInstanceByStartUser(userId, cancelReqVO);
        return success(true);
    }


    @Override
    public CommonResult<BpmProcessInstanceQueryRespDTO> getProcessInstance(String id) {
        HistoricProcessInstance instance = processInstanceService.getHistoricProcessInstance(id);
        // 租户隔离：跨租户的实例视为不存在，避免对账读到别的租户的流程
        if (instance == null || !Objects.equals(instance.getTenantId(), FlowableUtils.getTenantId())) {
            return success(null);
        }
        return success(convert(instance));
    }

    @Override
    public CommonResult<List<BpmProcessInstanceQueryRespDTO>> getProcessInstanceListByBusinessKey(
            String processDefinitionKey, String businessKey) {
        List<HistoricProcessInstance> instances = processInstanceService.getHistoricProcessInstanceListByBusinessKey(
                processDefinitionKey, businessKey);
        if (instances == null || instances.isEmpty()) {
            return success(List.of());
        }
        String tenantId = FlowableUtils.getTenantId();
        return success(instances.stream()
                .filter(instance -> Objects.equals(instance.getTenantId(), tenantId))
                .map(this::convert)
                .collect(Collectors.toList()));
    }

    @Override
    public CommonResult<List<Long>> getCurrentAssigneeUserIds(String processInstanceId) {
        HistoricProcessInstance instance = processInstanceService.getHistoricProcessInstance(processInstanceId);
        if (instance == null || !Objects.equals(instance.getTenantId(), FlowableUtils.getTenantId())) {
            return success(List.of());
        }
        return success(taskService.getRunningTaskListByProcessInstanceId(processInstanceId, true, null).stream()
                .map(Task::getAssignee).map(NumberUtils::parseLong).filter(Objects::nonNull).distinct()
                .collect(Collectors.toList()));
    }

    private BpmProcessInstanceQueryRespDTO convert(HistoricProcessInstance instance) {
        BpmProcessInstanceQueryRespDTO dto = new BpmProcessInstanceQueryRespDTO();
        dto.setId(instance.getId());
        dto.setProcessDefinitionKey(instance.getProcessDefinitionKey());
        dto.setBusinessKey(instance.getBusinessKey());
        dto.setTenantId(instance.getTenantId());
        dto.setStatus(FlowableUtils.getProcessInstanceStatus(instance));
        dto.setEndTime(instance.getEndTime() != null
                ? LocalDateTime.ofInstant(instance.getEndTime().toInstant(), ZoneId.systemDefault()) : null);
        return dto;
    }

}
