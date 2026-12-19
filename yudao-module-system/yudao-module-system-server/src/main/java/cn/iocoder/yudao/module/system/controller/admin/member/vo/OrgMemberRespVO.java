package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 组织成员 Response VO")
@Data
public class OrgMemberRespVO {

    @Schema(description = "成员编号（同用户编号）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long userId;

    @Schema(description = "昵称", requiredMode = Schema.RequiredMode.REQUIRED, example = "张三")
    private String nickname;

    @Schema(description = "部门编号", example = "9001")
    private Long deptId;

    @Schema(description = "部门名称", example = "QA一部")
    private String deptName;

    @Schema(description = "手机号", example = "13800000000")
    private String mobile;

    @Schema(description = "邮箱", example = "a@b.com")
    private String email;

}
