package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 打卡记录分页 Request VO。
 *
 * <p>{@code userId} 只对「管理端按人查」有意义；本人查询接口会忽略它并强制用登录态的用户编号。
 */
@Schema(description = "管理后台 - 考勤打卡分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ForayAttendancePunchPageReqVO extends PageParam {

    @Schema(description = "用户编号（仅管理端生效）", example = "1")
    private Long userId;

    @Schema(description = "打卡时刻范围（yyyy-MM-dd HH:mm:ss，也接受 ISO yyyy-MM-ddTHH:mm:ss）", example = "[]")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND,
            fallbackPatterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSS"})
    private LocalDateTime[] punchTime;

    @Schema(description = "打卡类型：1 签到 / 2 签退", example = "1")
    private Integer punchType;

    @Schema(description = "状态：0 正常 / 1 已作废", example = "0")
    private Integer status;

}
