package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 采购申请提交审批 Request VO
 *
 * 没有任何业务字段：审批人由服务端通过部门负责人推导，ID 取自登录态。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请提交审批 Request VO")
@Data
public class ProcurementApplicationSubmitReqVO {

    @Schema(description = "申请编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "申请编号不能为空")
    private Long id;

    @Schema(description = "审批说明（可选）")
    private String reason;

}