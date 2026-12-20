package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Schema(description = "管理后台 - 组织成员在途任务交接 Request VO")
@Data
public class OrgMemberHandoverReqVO {

    @Schema(description = "在途任务编号（BPM 任务 id）", requiredMode = Schema.RequiredMode.REQUIRED, example = "task-1")
    @NotBlank(message = "在途任务编号不能为空")
    @Size(max = 64, message = "在途任务编号不能超过 64 个字符")
    private String taskId;

    @Schema(description = "接收人用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9002")
    @NotNull(message = "接收人不能为空")
    private Long assigneeUserId;

    @Schema(description = "操作原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "原负责人离队")
    @NotBlank(message = "操作原因不能为空")
    @Size(max = 255, message = "操作原因不能超过 255 个字符")
    private String reason;

}
