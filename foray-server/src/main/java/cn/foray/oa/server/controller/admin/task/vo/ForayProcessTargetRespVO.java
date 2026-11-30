package cn.foray.oa.server.controller.admin.task.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 流程实例对应的业务对象。
 *
 * <p>{@code bizType + businessId} 就是前端需要的全部信息：拼出
 * {@code /tasks?id=3} 或 {@code /procurement?id=7} 直接打开那一条。
 */
@Data
@Schema(description = "管理后台 - Foray 流程业务定位 Response VO")
public class ForayProcessTargetRespVO {

    public static final String BIZ_TYPE_TASK = "task";

    public static final String BIZ_TYPE_PROCUREMENT = "procurement";

    public static final String BIZ_TYPE_UNKNOWN = "unknown";

    @Schema(description = "流程实例编号", requiredMode = Schema.RequiredMode.REQUIRED)
    private String processInstanceId;

    @Schema(description = "流程定义标识", example = "foray_task_accept")
    private String processDefinitionKey;

    @Schema(description = "业务主键（原样返回，便于排查形态不规整的数据）", example = "32")
    private String businessKey;

    @Schema(description = "业务类型：task / procurement / unknown", example = "task")
    private String bizType;

    @Schema(description = "业务编号；businessKey 不是数字时为 null", example = "32")
    private Long businessId;

}
