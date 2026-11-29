package cn.foray.oa.server.controller.admin.core.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import lombok.Data;

/**
 * 事项验收 Request VO。
 *
 * <p>阶段 2 不接 Flowable，验收直接写 {@code accept_result} + 落一条
 * {@code foray_task_accept_log}。结论枚举与旧门户一致：1 通过 / 2 退回 / 3 取消。
 */
@Schema(description = "管理后台 - Foray 事项验收 Request VO")
@Data
public class ForayTaskAcceptReqVO {

    @Schema(description = "验收结论：1通过/2退回/3取消", requiredMode = RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "验收结论不能为空")
    @Min(value = 1, message = "验收结论只能是 1/2/3")
    @Max(value = 3, message = "验收结论只能是 1/2/3")
    private Integer result;

    @Schema(description = "验收意见", example = "结构强度复算通过")
    private String comment;

}
