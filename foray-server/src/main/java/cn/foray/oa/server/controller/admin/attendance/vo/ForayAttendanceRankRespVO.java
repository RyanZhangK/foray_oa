package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 考勤排行榜响应。
 *
 * <p>{@code rule} 必须回给前端：这张榜的排名要展示给被排的人看，
 * 「我为什么输给他」必须能自己解释清楚，否则它会变成一件需要口头澄清的事。
 */
@Schema(description = "管理后台 - Foray 考勤排行榜 Response VO")
@Data
public class ForayAttendanceRankRespVO {

    @Schema(description = "统计区间开始（含）", requiredMode = Schema.RequiredMode.REQUIRED, example = "[2026,12,1]")
    private LocalDate periodFrom;

    @Schema(description = "统计区间结束（含）", requiredMode = Schema.RequiredMode.REQUIRED, example = "[2026,12,1]")
    private LocalDate periodTo;

    @Schema(description = "统计口径：ALL=全队（跨组），GROUP=单组或调用者可见组内", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "ALL")
    private String scope;

    @Schema(description = "排名明细，按名次升序（名次相同则按 userId 升序保证稳定）",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Item> items;

    @Schema(description = "排名规则（前端直接展示这个字符串）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "按统计区间内总工时降序；同分并列同名次（竞争排名）")
    private String rule;

    /**
     * 榜单一行。
     */
    @Schema(description = "管理后台 - 考勤排行榜单行")
    @Data
    public static class Item {

        @Schema(description = "名次（竞争排名：1,2,2,4）", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer rank;

        @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "285")
        private Long userId;

        @Schema(description = "显示名", example = "机械小王")
        private String nickname;

        @Schema(description = "所属组名称", example = "机械组")
        private String deptName;

        @Schema(description = "区间内总工时（四位小数）", requiredMode = Schema.RequiredMode.REQUIRED, example = "168.5000")
        private BigDecimal totalHours;

        @Schema(description = "区间内达标周数（周起点落在区间内的已结算周里 ok=true 的数量）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "4")
        private Integer okWeeks;

        @Schema(description = "区间内请假天数", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer leaveDays;

        @Schema(description = "区间内异常天数（有未签退会话的天）", requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
        private Integer anomalyDays;

    }

}