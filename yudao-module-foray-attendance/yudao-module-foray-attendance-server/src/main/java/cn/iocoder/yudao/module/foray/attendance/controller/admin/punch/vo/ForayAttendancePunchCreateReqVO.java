package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 打卡 Request VO。
 *
 * <p><b>刻意没有 {@code userId} 字段</b>：这是需求里点名的红线「禁止替他人打卡」。
 * 用户身份只从登录态（{@code SecurityFrameworkUtils.getLoginUserId()}）取，
 * 前端即使偷偷多传一个 {@code userId}，Jackson 也会因为 VO 上没有这个属性而丢弃它。
 *
 * <p>{@code clientRequestId} 是幂等键：客户端每次「点击打卡」生成一次并复用（重试时不要重新生成），
 * 服务端据此保证同一请求重放只落一行。
 */
@Schema(description = "管理后台 - 考勤打卡 Request VO")
@Data
public class ForayAttendancePunchCreateReqVO {

    @Schema(description = "打卡类型：1 签到 / 2 签退", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "打卡类型不能为空")
    @Min(value = 1, message = "打卡类型不正确")
    @Max(value = 2, message = "打卡类型不正确")
    private Integer punchType;

    @Schema(description = "客户端请求号（幂等键，重试时复用）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "9f1c2a7e-3b4d-4e5f-8a90-1b2c3d4e5f60")
    @NotBlank(message = "客户端请求号不能为空")
    @Size(max = 64, message = "客户端请求号长度不能超过 64")
    private String clientRequestId;

    @Schema(description = "来源：1 Web / 2 移动端；不传默认 1", example = "1")
    @Min(value = 1, message = "来源不正确")
    @Max(value = 2, message = "来源不正确")
    private Integer source;

    @Schema(description = "设备标识（可选）", example = "web-chrome-mac")
    @Size(max = 128, message = "设备标识长度不能超过 128")
    private String deviceId;

}
