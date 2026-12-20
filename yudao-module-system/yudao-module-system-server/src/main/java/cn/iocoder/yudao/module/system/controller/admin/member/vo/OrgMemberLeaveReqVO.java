package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Schema(description = "管理后台 - 组织成员离队 Request VO")
@Data
public class OrgMemberLeaveReqVO {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9001")
    @NotNull(message = "用户编号不能为空")
    private Long userId;

    @Schema(description = "操作原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "离职")
    @NotBlank(message = "操作原因不能为空")
    @Size(max = 255, message = "操作原因不能超过 255 个字符")
    private String reason;

}
