package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Schema(description = "管理后台 - 组织成员入队 Request VO")
@Data
public class OrgMemberJoinReqVO {

    @Schema(description = "已有用户编号；为空时按账号信息创建新用户", example = "9001")
    private Long userId;

    @Schema(description = "目标部门编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9001")
    @NotNull(message = "目标部门不能为空")
    private Long deptId;

    @Schema(description = "操作原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "新成员入职")
    @NotBlank(message = "操作原因不能为空")
    @Size(max = 255, message = "操作原因不能超过 255 个字符")
    private String reason;

    @Schema(description = "账号（userId 为空创建新用户时必填）", example = "qa_new")
    @Size(max = 30, message = "账号长度不能超过 30 个字符")
    private String username;

    @Schema(description = "初始密码（userId 为空创建新用户时必填）", example = "123456")
    private String password;

    @Schema(description = "昵称（userId 为空创建新用户时必填）", example = "新成员")
    @Size(max = 30, message = "昵称长度不能超过 30 个字符")
    private String nickname;

}
