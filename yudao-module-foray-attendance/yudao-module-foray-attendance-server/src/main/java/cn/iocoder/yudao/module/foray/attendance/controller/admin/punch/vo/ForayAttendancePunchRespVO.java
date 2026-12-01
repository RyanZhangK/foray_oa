package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 打卡记录 Response VO。
 *
 * <p>时间字段显式标注 {@code @JsonFormat}：框架默认把 {@code LocalDateTime} 序列化成毫秒时间戳，
 * 保留「北京墙上时间」的语义会让前端对不上时区，这里统一按人可读的字符串返回。
 */
@Schema(description = "管理后台 - 考勤打卡 Response VO")
@Data
public class ForayAttendancePunchRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "用户编号", example = "1")
    private Long userId;

    @Schema(description = "打卡时刻", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime punchTime;

    @Schema(description = "打卡类型：1 签到 / 2 签退", example = "1")
    private Integer punchType;

    @Schema(description = "来源：1 Web / 2 移动端 / 3 更正 / 4 导入", example = "1")
    private Integer source;

    @Schema(description = "客户端请求号", example = "9f1c2a7e-3b4d-4e5f-8a90-1b2c3d4e5f60")
    private String clientRequestId;

    @Schema(description = "被更正的原始打卡编号", example = "1023")
    private Long correctedFromId;

    @Schema(description = "更正说明", example = "漏签退")
    private String correctionNote;

    @Schema(description = "状态：0 正常 / 1 已作废", example = "0")
    private Integer status;

    @Schema(description = "创建时间", example = "2026-11-30 09:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime createTime;

}
