package cn.foray.oa.server.controller.admin.legacy.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 修改某人切流状态。
 *
 * <p>{@code note} 不强制但强烈建议写：几轮之后没人记得为什么把某人切了，
 * 反悔时只能靠它。手册里也写了「改之前先把 prev_cutover 记下来」，
 * 而 prev_cutover 由服务端自动记录，不需要调用方传。
 */
@Schema(description = "切流台账 - 修改请求")
@Data
public class ForayLegacyCutoverSaveReqVO {

    @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "285")
    @NotNull(message = "用户编号不能为空")
    private Long userId;

    @Schema(description = "是否已切：true 表示该用户在旧门户只读", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    @NotNull(message = "切流状态不能为空")
    private Boolean cutover;

    @Schema(description = "批次号", example = "rel-1")
    private String batchNo;

    @Schema(description = "说明", example = "2026-12 第一批试行")
    private String note;
}