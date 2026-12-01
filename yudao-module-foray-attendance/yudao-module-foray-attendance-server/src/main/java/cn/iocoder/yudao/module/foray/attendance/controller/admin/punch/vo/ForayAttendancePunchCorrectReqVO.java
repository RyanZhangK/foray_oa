package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 打卡更正 Request VO。
 *
 * <p>更正<b>不修改也不删除</b>原记录，而是追加一条 {@code corrected_from_id = 原编号} 的新记录，
 * 同时把原记录标记作废（{@code status = 1}）。理由：周结算的版本指纹是「打卡集合」的函数，
 * 原地改时间会让历史版本的指纹失去意义；追加后旧版本依旧可复现，新版本指纹自然变化。
 *
 * <p>更正必须写明原因：这是唯一会改变「谁、几点打的卡」的操作，必须留痕。
 */
@Schema(description = "管理后台 - 考勤打卡更正 Request VO")
@Data
public class ForayAttendancePunchCorrectReqVO {

    @Schema(description = "更正后的打卡时刻（北京时间）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "2026-11-30 09:00:00")
    @NotNull(message = "更正后的打卡时刻不能为空")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime newPunchTime;

    @Schema(description = "更正后的打卡类型：1 签到 / 2 签退；不传沿用原值", example = "1")
    @Min(value = 1, message = "打卡类型不正确")
    @Max(value = 2, message = "打卡类型不正确") // L5：非枚举值此前能穿过校验一路写进库，最后在别处炸成空指针
    @NotNull(message = "更正后的打卡类型不能为空")
    private Integer newPunchType;

    @Schema(description = "更正原因", requiredMode = Schema.RequiredMode.REQUIRED, example = "漏签退，实际 18:30 下班")
    @NotBlank(message = "更正原因不能为空")
    @Size(max = 255, message = "更正原因长度不能超过 255")
    private String reason;

}
