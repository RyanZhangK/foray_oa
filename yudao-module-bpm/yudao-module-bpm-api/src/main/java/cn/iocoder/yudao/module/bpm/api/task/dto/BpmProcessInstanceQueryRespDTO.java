package cn.iocoder.yudao.module.bpm.api.task.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * RPC 服务 - 流程实例查询 Response DTO
 *
 * <p>仅暴露对账所需的只读字段：实例编号、流程定义标识、业务键、租户、状态、结束时间。
 *
 * @author foray
 */
@Schema(description = "RPC 服务 - 流程实例查询 Response DTO")
@Data
public class BpmProcessInstanceQueryRespDTO {

    @Schema(description = "流程实例编号", requiredMode = Schema.RequiredMode.REQUIRED)
    private String id;

    @Schema(description = "流程定义的标识")
    private String processDefinitionKey;

    @Schema(description = "业务的唯一标识")
    private String businessKey;

    @Schema(description = "租户编号")
    private String tenantId;

    @Schema(description = "流程实例状态", example = "1")
    private Integer status;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

}
