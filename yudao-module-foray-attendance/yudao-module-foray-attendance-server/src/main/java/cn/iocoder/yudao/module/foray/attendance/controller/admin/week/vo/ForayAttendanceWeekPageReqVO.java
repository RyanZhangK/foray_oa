package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 周结算分页 Request VO（默认返回每个用户每周的最新版本）。
 */
@Schema(description = "管理后台 - 考勤周结算分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ForayAttendanceWeekPageReqVO extends PageParam {

    @Schema(description = "用户编号（仅管理端生效）", example = "1")
    private Long userId;

    @Schema(description = "考勤周范围（按周一匹配）", example = "[]")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] weekStartDate;

    @Schema(description = "是否达标", example = "true")
    private Boolean metRequired;

}
