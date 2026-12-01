package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 日程时间调整 VO。
 *
 * <p>为什么把「改时间」单独拆出来（不复用通用更新）：
 * 改时间是唯一会<b>重建提醒</b>的操作，需要行锁 + 「作废旧提醒 + 建新提醒」在同一事务内完成；
 * 通用更新里有大量不相关字段，混在一起容易写出「更新了名字却顺手重置了提醒」这种副作用。
 *
 * <p>日期与时刻的精度语义同 {@link ForayScheduleCreateReqVO}：纯日期精度时时刻会被忽略。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程时间调整 Request VO")
public class ForayScheduleTimeUpdateReqVO {

    @Schema(description = "日程编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "日程编号不能为空")
    private Long id;

    @Schema(description = "开始日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-03-01")
    @NotNull(message = "开始日期不能为空")
    private LocalDate startDate;

    @Schema(description = "开始时刻")
    private LocalDateTime startTime;

    @Schema(description = "结束日期（留空等于开始日期）", example = "2026-03-02")
    private LocalDate endDate;

    @Schema(description = "结束时刻")
    private LocalDateTime endTime;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻（留空沿用原值）")
    private Integer precision;

    @Schema(description = "类型：1 时间点 / 2 时间段（留空沿用原值）")
    private Integer type;

    @Schema(description = "是否全天（留空按精度推断）")
    private Boolean allDay;

    /**
     * 时间段必须有结束日期或结束时刻之一，否则无从判断「段」到哪里结束。
     * 时间点则允许只给开始。
     */
    @AssertTrue(message = "时间段必须指定结束日期或结束时刻")
    @Schema(hidden = true)
    public boolean isEndProvidedForPeriod() {
        if (!ForayScheduleTypeEnum.PERIOD.getType().equals(type)) {
            return true;
        }
        return endDate != null || endTime != null;
    }

    /**
     * 纯日期精度时不允许携带时刻，否则「切回纯日期」的语义会变得含糊。
     */
    @AssertTrue(message = "纯日期精度不能携带时刻")
    @Schema(hidden = true)
    public boolean isTimeConsistentWithPrecision() {
        if (precision == null || precision != ForayTimePrecisionEnum.DATE_ONLY.getValue()) {
            return true;
        }
        return startTime == null && endTime == null;
    }

}