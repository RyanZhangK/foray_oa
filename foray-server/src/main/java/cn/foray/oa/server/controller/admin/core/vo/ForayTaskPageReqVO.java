package cn.foray.oa.server.controller.admin.core.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 事项分页 Request VO。
 */
@Schema(description = "管理后台 - Foray 事项分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskPageReqVO extends PageParam {

    @Schema(description = "事项名称，模糊匹配", example = "打样")
    private String name;

    @Schema(description = "项目编号（按多项目关联匹配）", example = "1")
    private Long projectId;

    @Schema(description = "主责组部门编号", example = "155")
    private Long ownerDeptId;

    @Schema(description = "优先级", example = "P1")
    private String priority;

    @Schema(description = "执行状态", example = "1")
    private Integer execStatus;

    @Schema(description = "验收结果", example = "1")
    private Integer acceptResult;

    @Schema(description = "只看临期与逾期（true 时服务层用 ForayDueRule 过滤，分页基于过滤后总数）", example = "true")
    private Boolean overdueOnly;

    @Schema(description = "数据权限：可见的部门编号集合（服务层填充）", hidden = true)
    private List<Long> ownerDeptIds;

    @Schema(description = "数据权限：本组参与协作的事项编号集合（服务层填充）", hidden = true)
    private List<Long> collabTaskIds;

}
