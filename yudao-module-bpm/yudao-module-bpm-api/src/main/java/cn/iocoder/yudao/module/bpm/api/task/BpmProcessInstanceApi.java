package cn.iocoder.yudao.module.bpm.api.task;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceQueryRespDTO;
import cn.iocoder.yudao.module.bpm.enums.ApiConstants;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.validation.Valid;

import java.util.List;

@FeignClient(name = ApiConstants.NAME) // TODO 芋艿：fallbackFactory =
@Tag(name = "RPC 服务 - 流程实例")
public interface BpmProcessInstanceApi {

    String PREFIX = ApiConstants.PREFIX + "/process-instance";

    @PostMapping(PREFIX + "/create")
    @Operation(summary = "创建流程实例（提供给内部），返回实例编号")
    @Parameter(name = "userId", description = "用户编号", required = true, example = "1")
    CommonResult<String> createProcessInstance(@RequestParam("userId") Long userId,
                                               @Valid @RequestBody BpmProcessInstanceCreateReqDTO reqDTO);

    @PostMapping(PREFIX + "/cancel-by-start-user")
    @Operation(summary = "取消流程实例（提供给内部）")
    CommonResult<Boolean> cancelProcessInstanceByStartUser(
            @RequestParam("userId") Long userId,
            @RequestParam("processInstanceId") String processInstanceId,
            @RequestParam("reason") String reason);


    @GetMapping(PREFIX + "/get")
    @Operation(summary = "获得流程实例（提供给内部）")
    @Parameter(name = "id", description = "流程实例编号", required = true)
    CommonResult<BpmProcessInstanceQueryRespDTO> getProcessInstance(@RequestParam("id") String id);

    @GetMapping(PREFIX + "/list-by-business-key")
    @Operation(summary = "按流程定义 + 业务键获得流程实例列表（提供给内部）")
    @Parameter(name = "processDefinitionKey", description = "流程定义的标识", required = true)
    @Parameter(name = "businessKey", description = "业务的唯一标识", required = true)
    CommonResult<List<BpmProcessInstanceQueryRespDTO>> getProcessInstanceListByBusinessKey(
            @RequestParam("processDefinitionKey") String processDefinitionKey,
            @RequestParam("businessKey") String businessKey);

    @GetMapping(PREFIX + "/current-assignees")
    @Operation(summary = "获得流程实例当前运行任务的审批人编号（提供给内部）")
    @Parameter(name = "processInstanceId", description = "流程实例编号", required = true)
    CommonResult<List<Long>> getCurrentAssigneeUserIds(@RequestParam("processInstanceId") String processInstanceId);

}
