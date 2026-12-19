package cn.iocoder.yudao.module.system.controller.admin.member.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

@Schema(description = "管理后台 - 组织成员分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class OrgMemberPageReqVO extends PageParam {

    @Schema(description = "搜索关键字（姓名、手机号、邮箱、账号）", example = "张")
    private String keyword;

    @Schema(description = "部门编号", example = "1024")
    private Long deptId;

}
