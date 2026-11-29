package cn.foray.oa.module.core.business.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 工作台待办摘要（个人视角）。
 *
 * <p>只统计「与我有关且未完成」的事项：主负责人或协作人包含我，
 * 且验收结果不是通过 / 取消。排序口径由调用方决定（默认按截止边界升序、无截止的排最后）。
 */
@Schema(description = "工作台待办摘要")
@Data
public class ForayWorkbenchSummaryRespDTO implements Serializable {

    @Schema(description = "用户编号", example = "1024")
    private Long userId;

    @Schema(description = "待办事项总数（未完成且与我有关）", example = "7")
    private Integer openCount;

    @Schema(description = "其中已逾期数", example = "2")
    private Integer overdueCount;

    @Schema(description = "其中 72 小时内临期数", example = "1")
    private Integer dueSoonCount;

    @Schema(description = "其中没有填截止时间的数量（进数据质量页）", example = "1")
    private Integer missingDueCount;

    @Schema(description = "最近一个截止边界（epoch 毫秒），无待办时为 null", example = "1798761600000")
    private Long nextDueBoundary;

    @Schema(description = "统计时刻，便于前端判断数据新鲜度")
    private LocalDateTime sampledAt;

}