package cn.foray.oa.server.controller.admin.core.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 里程碑分页 Request VO。
 */
@Schema(description = "管理后台 - Foray 里程碑分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayMilestonePageReqVO extends PageParam {

    @Schema(description = "里程碑名称，模糊匹配", example = "区域赛")
    private String name;

    @Schema(description = "关联项目编号", example = "1")
    private Long projectId;

    @Schema(description = "节点类型", example = "比赛")
    private String kind;

    @Schema(description = "展示状态集合（服务层填充：组员只看展示态）", hidden = true)
    private List<Integer> visibilities;

}
