package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 采购申请统计 Response VO（OA-05/12）。
 *
 * <p>统计口径与采购列表完全一致（同一过滤条件 + 同一数据范围），由服务端一条聚合 SQL 计算；
 * 金额用字符串 2 位小数返回，前端不参与浮点求和。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请统计 Response VO")
@Data
public class ProcurementApplicationStatisticsRespVO {

    @Schema(description = "范围内全部申请数", example = "138")
    private Long totalCount;

    @Schema(description = "按业务状态分组计数，固定包含 0..7 八项（为 0 也返回）")
    private List<StatusCount> statusCounts;

    @Schema(description = "在途（审批中）申请数 = 状态 1 + 2", example = "0")
    private Long inFlightCount;

    @Schema(description = "已审批申请数 = 状态 3 + 6 + 7", example = "0")
    private Long approvedCount;

    @Schema(description = "已审批金额合计（状态 3 + 6 + 7 的 total_amount，2 位小数字符串）", example = "0.00")
    private String approvedAmount;

    @Schema(description = "单个业务状态的计数")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StatusCount {

        @Schema(description = "业务状态 0..7", example = "0")
        private Integer status;

        @Schema(description = "数量", example = "1")
        private Long count;

    }

}
