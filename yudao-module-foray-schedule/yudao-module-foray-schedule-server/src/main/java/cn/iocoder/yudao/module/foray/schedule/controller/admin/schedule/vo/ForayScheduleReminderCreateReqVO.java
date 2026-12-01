package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 日程提醒创建 VO（独立子资源，主表没有任何 notify 字段）。
 *
 * <p>{@code advanceMinutes} 相对<b>截止边界</b>倒推：
 * <ul>
 *   <li>纯日期日程：边界是「次日 00:00」（与旧 ForayDueRule 一致），提前 1 天 = 前一天 00:00；</li>
 *   <li>精确时刻日程：边界就是结束时刻本身。</li>
 * </ul>
 * 这样「日界线在次日零点」与「到点提醒」共用同一套倒推逻辑，不需要为两种精度写两条分支。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程提醒创建 Request VO")
public class ForayScheduleReminderCreateReqVO {

    @Schema(description = "日程编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "日程编号不能为空")
    private Long scheduleId;

    @Schema(description = "提前分钟数（0 表示准点；最多提前 30 天）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "60")
    @NotNull(message = "提前分钟数不能为空")
    @Min(value = 0, message = "提前分钟数不能小于 0")
    @Max(value = 43200, message = "提前分钟数不能超过 30 天")
    private Integer advanceMinutes;

    @Schema(description = "启用状态：true 启用 / false 停用（留空视为启用）", example = "true")
    private Boolean enabled;

}