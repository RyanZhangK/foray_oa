package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 日程取消 VO（软取消：状态改 2，同时作废提醒）。
 *
 * <p>取消不等于删除：已取消的日程仍可查、可恢复，且停在「已取消」的提醒保留审计痕迹。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程取消 Request VO")
public class ForayScheduleCancelReqVO {

    @Schema(description = "日程编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "日程编号不能为空")
    private Long id;

    @Schema(description = "取消原因", example = "需求变更")
    private String reason;

}