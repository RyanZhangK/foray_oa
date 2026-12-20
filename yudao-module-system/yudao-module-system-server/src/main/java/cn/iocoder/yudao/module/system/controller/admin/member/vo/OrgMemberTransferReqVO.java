package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Schema(description = "管理后台 - 组织成员转组 Request VO")
@Data
public class OrgMemberTransferReqVO {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9001")
    @NotNull(message = "用户编号不能为空")
    private Long userId;

    @Schema(description = "目标部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9002")
    @NotNull(message = "目标部门不能为空")
    private Long deptId;

    @Schema(description = "操作原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "组织调整")
    @NotBlank(message = "操作原因不能为空")
    @Size(max = 255, message = "操作原因不能超过 255 个字符")
    private String reason;

}
