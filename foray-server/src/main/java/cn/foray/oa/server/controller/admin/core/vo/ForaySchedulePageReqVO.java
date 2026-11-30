package cn.foray.oa.server.controller.admin.core.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程分页 Request VO。
 */
@Schema(description = "管理后台 - Foray 日程分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForaySchedulePageReqVO extends PageParam {

    @Schema(description = "日程名称，模糊匹配", example = "周会")
    private String name;

    @Schema(description = "关联项目编号", example = "1")
    private Long projectId;

    @Schema(description = "活动类型", example = "例会")
    private String kind;

    @Schema(description = "状态", example = "1")
    private Integer status;

    @Schema(description = "开始时间起")
    private LocalDateTime startFrom;

    @Schema(description = "开始时间止")
    private LocalDateTime startTo;

    @Schema(description = "数据权限：可见的部门编号集合（服务层填充）", hidden = true)
    private List<Long> visibleDeptIds;

    /**
     * 数据权限：调用者本人。
     *
     * <p>「参与人是我」是日程的独立可见路径（团队日程常常只挂参与人不挂组），
     * 所以分页 SQL 除了组归属，还要能按这个编号命中参与人表。
     */
    @Schema(hidden = true)
    private Long visibleUserId;

}
