package cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 结算批次日志分页 Request VO。
 */
@Schema(description = "管理后台 - 考勤结算批次日志分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ForayAttendanceSettlementLogPageReqVO extends PageParam {

    @Schema(description = "考勤周范围（按周一匹配）", example = "[]")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] weekStartDate;

    @Schema(description = "触发来源：1 定时任务 / 2 手动", example = "1")
    private Integer triggerSource;

}
