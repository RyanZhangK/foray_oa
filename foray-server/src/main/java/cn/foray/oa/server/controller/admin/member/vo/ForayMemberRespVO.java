package cn.foray.oa.server.controller.admin.member.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 成员目录项。
 *
 * <p>只暴露「选人」需要的六个字段：前端四处（日程接收范围预览、采购申请人下拉、
 * 考勤人名、管理中心组织）都是拿它渲染一个下拉或一名一行，
 * 不关心里程碑、上次登录之类的东西。少返回比多返回安全——
 * 这个接口的调用面比考勤/采购宽，任何多出来的字段都会变成「顺手就用了」的隐式契约。
 */
@Schema(description = "管理后台 - Foray 成员目录项")
@Data
public class ForayMemberRespVO {

    @Schema(description = "用户编号（system_users.id）", requiredMode = Schema.RequiredMode.REQUIRED, example = "285")
    private Long userId;

    @Schema(description = "显示名（system_users.nickname）", example = "机械小王")
    private String nickname;

    @Schema(description = "登录名（system_users.username）", example = "mec001")
    private String username;

    @Schema(description = "所属组部门编号（system_dept.id）", example = "155")
    private Long deptId;

    @Schema(description = "所属组名称", example = "机械组")
    private String deptName;

    @Schema(description = "账号状态：0 启用（本接口只返回启用的人，字段留给前端做灰显判断）", example = "0")
    private Integer status;

}