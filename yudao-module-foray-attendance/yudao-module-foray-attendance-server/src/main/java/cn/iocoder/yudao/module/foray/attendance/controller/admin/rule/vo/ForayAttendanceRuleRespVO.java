package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 考勤规则 Response VO。
 */
@Schema(description = "管理后台 - 考勤规则 Response VO")
@Data
public class ForayAttendanceRuleRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "规则名", example = "default")
    private String name;

    @Schema(description = "每周最低有效工时（分钟）", example = "1800")
    private Integer requiredMinutesPerWeek;

    @Schema(description = "每周最低有效工时（小时）", example = "30.0000")
    private BigDecimal requiredHours;

    @Schema(description = "状态：0 开启 / 1 关闭", example = "0")
    private Integer status;

    @Schema(description = "备注", example = "每周 30 小时")
    private String remark;

    @Schema(description = "创建时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

}
