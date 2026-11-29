package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 采购单组长批复 Request VO。
 *
 * <p>结论只有两值：1 通过、2 退回。撤回（3）不属于批复动作，
 * 走流程实例的撤销，不从这个端点进来。
 */
@Schema(description = "管理后台 - Foray 采购单组长批复 Request VO")
@Data
public class ForayProcurementApproveReqVO {

    @Schema(description = "批复结论：1 通过 / 2 退回", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "批复结论不能为空")
    private Integer result;

    @Schema(description = "审批意见", example = "同意采购")
    private String comment;

    @Schema(description = "流程实例编号（走 BPM 时带，手工批复时为空）", example = "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d")
    private String processInstanceId;

}
