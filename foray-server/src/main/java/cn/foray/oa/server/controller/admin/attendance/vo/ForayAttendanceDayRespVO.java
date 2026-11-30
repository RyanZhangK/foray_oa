package cn.foray.oa.server.controller.admin.attendance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 单日考勤明细（本人周视图与组长按组查看共用一份）。
 *
 * <p>{@code hours} 一律由服务端用纯函数现算，请求体里没有这个字段——
 * 「让客户端报时长」会让「严格有完整签到签退才计时长」这条口径形同虚设。
 */
@Schema(description = "管理后台 - 考勤单日明细")
@Data
public class ForayAttendanceDayRespVO {

    @Schema(description = "日期", example = "2026-11-30")
    private LocalDate day;

    @Schema(description = "星期（1=周一 … 7=周日）", example = "1")
    private Integer weekday;

    @Schema(description = "当日有效时长", example = "6.5000")
    private BigDecimal hours;

    @Schema(description = "按日期分界切分后的片段（跨天加班会拆成两段）", example = "[6.5000]")
    private java.util.List<BigDecimal> spans;

    @Schema(description = "当日闭合的会话数", example = "1")
    private Integer closedSessions;

    @Schema(description = "当日未闭合的会话数（>0 即异常）", example = "0")
    private Integer openSessions;

    @Schema(description = "当日最早签到时刻")
    private LocalDateTime firstCheckInAt;

    @Schema(description = "当日最晚签退时刻")
    private LocalDateTime lastCheckOutAt;

    @Schema(description = "是否请假")
    private Boolean onLeave;

    @Schema(description = "是否异常（签了到没签退）", example = "false")
    private Boolean abnormal;

    @Schema(description = "当日值日人员编号（按日期登记优先，其次按星期）", example = "[285]")
    private java.util.List<Long> dutyUserIds;

}