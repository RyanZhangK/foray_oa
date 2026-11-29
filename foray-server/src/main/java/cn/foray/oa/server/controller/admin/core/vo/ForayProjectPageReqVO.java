package cn.foray.oa.server.controller.admin.core.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 项目分页 Request VO。
 *
 * <p>{@code ownerDeptIds} 不来自前端，而是服务层按登录人的组别算出的**数据权限过滤条件**：
 * 组员只能看本组主责或参与协作的项目，站长 / 维护员看全部。
 */
@Schema(description = "管理后台 - Foray 项目分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProjectPageReqVO extends PageParam {

    @Schema(description = "项目名称，模糊匹配", example = "云台")
    private String name;

    @Schema(description = "项目状态", example = "进行中")
    private String status;

    @Schema(description = "主责组部门编号", example = "155")
    private Long ownerDeptId;

    @Schema(description = "数据权限：可见的部门编号集合（服务层填充，前端无需传）", hidden = true)
    private List<Long> ownerDeptIds;

    @Schema(description = "数据权限：可见的项目编号集合（服务层填充，用于协作过滤）", hidden = true)
    private List<Long> collabProjectIds;

}
