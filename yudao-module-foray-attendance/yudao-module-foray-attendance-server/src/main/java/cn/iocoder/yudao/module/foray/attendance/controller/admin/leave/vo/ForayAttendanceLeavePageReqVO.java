package cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 请假记录分页 Request VO。
 */
@Schema(description = "管理后台 - 考勤请假分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ForayAttendanceLeavePageReqVO extends PageParam {

    @Schema(description = "用户编号（仅管理端生效）", example = "1")
    private Long userId;

    @Schema(description = "请假日期范围", example = "[]")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate[] leaveDate;

    @Schema(description = "请假类型", example = "1")
    private Integer leaveKind;

}
