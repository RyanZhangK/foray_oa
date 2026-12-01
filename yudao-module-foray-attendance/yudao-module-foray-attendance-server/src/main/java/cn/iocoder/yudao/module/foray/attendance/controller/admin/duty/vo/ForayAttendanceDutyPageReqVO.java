package cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 值日分页 Request VO。
 */
@Schema(description = "管理后台 - 考勤值日分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ForayAttendanceDutyPageReqVO extends PageParam {

    @Schema(description = "值日日期范围", example = "[]")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] dutyDate;

    @Schema(description = "星期", example = "2")
    private Integer weekday;

    @Schema(description = "值日人员", example = "1")
    private Long userId;

}
