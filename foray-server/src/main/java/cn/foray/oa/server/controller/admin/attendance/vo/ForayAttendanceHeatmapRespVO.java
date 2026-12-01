package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 考勤热力图响应。
 *
 * <p>口径说明（前端不再重算，03-api-contract §4.1）：
 * <ul>
 *   <li>{@code hours} 是<b>当天</b>的有效时长，四位小数只在这里被格式化成两位字符串
 *       （页面按格子显示，两位就够；需要精度请用 {@code summary.totalHours}）；</li>
 *   <li>{@code ok} = 请假 或（有打卡时长 且 无未闭合会话）。请假不算缺勤
 *       （与周结算「整周请假记达标」同一条口径的日维度投影）；</li>
 *   <li>{@code anomaly} = 当天有签了到没签退的会话（严格口径下不计时长），
 *       请假当天不记异常——人本来就不在；</li>
 *   <li>{@code closedSessions / openSessions} 直接来自
 *       {@code ForayAttendanceCalculator.dayRows}，不做二次判断。</li>
 * </ul>
 */
@Schema(description = "管理后台 - Foray 考勤热力图 Response VO")
@Data
public class ForayAttendanceHeatmapRespVO {

    @Schema(description = "被统计的用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "285")
    private Long userId;

    @Schema(description = "统计区间开始（含）", requiredMode = Schema.RequiredMode.REQUIRED, example = "[2026,9,1]")
    private LocalDate from;

    @Schema(description = "统计区间结束（含）", requiredMode = Schema.RequiredMode.REQUIRED, example = "[2026,11,30]")
    private LocalDate to;

    @Schema(description = "逐日明细，按日期升序；区间内每天都有一行（没有打卡也占一行）",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Day> days;

    @Schema(description = "区间汇总", requiredMode = Schema.RequiredMode.REQUIRED)
    private Summary summary;

    /**
     * 单日格子。
     */
    @Schema(description = "管理后台 - 考勤热力图单日")
    @Data
    public static class Day {

        @Schema(description = "业务日期（Asia/Shanghai）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "[2026,9,1]")
        private LocalDate date;

        @Schema(description = "当天有效时长（两位小数字符串，便于直接贴进格子）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "6.09")
        private String hours;

        @Schema(description = "当天是否算正常", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean ok;

        @Schema(description = "当天是否请假", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        private Boolean onLeave;

        @Schema(description = "当天是否为异常日（有未签退会话）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "false")
        private Boolean anomaly;

        @Schema(description = "当天完整闭合的会话数", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
        private Integer closedSessions;

        @Schema(description = "当天未闭合的会话数", requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
        private Integer openSessions;

        @Schema(description = "当天是否该用户值日", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        private Boolean duty;

    }

    /**
     * 区间汇总。
     */
    @Schema(description = "管理后台 - 考勤热力图区间汇总")
    @Data
    public static class Summary {

        @Schema(description = "区间总工时（四位小数，已按天累加再四舍五入一次）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "412.7500")
        private BigDecimal totalHours;

        @Schema(description = "区间内「正常」的天数", requiredMode = Schema.RequiredMode.REQUIRED, example = "58")
        private Integer okDays;

        @Schema(description = "区间内异常天数", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer anomalyDays;

        @Schema(description = "区间内请假天数", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
        private Integer leaveDays;

    }

}