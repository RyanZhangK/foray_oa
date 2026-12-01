package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 日程时间窗统计 VO —— 给仪表盘 / 日历顶栏用。
 *
 * <p>口径说明：{@link #overlapCount} 是「与窗口有重叠」的全部日程数，
 * 而 {@link #pointCount} / {@link #periodCount} 按类型拆分，两者相加等于 overlapCount。
 * 已取消的日程不计入（仪表盘看的是「有事在发生」）。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程时间窗统计 Response VO")
public class ForayScheduleSummaryRespVO {

    @Schema(description = "窗口开始", example = "2026-03-01 00:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime rangeStart;

    @Schema(description = "窗口结束", example = "2026-03-31 23:59:59")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime rangeEnd;

    @Schema(description = "与窗口重叠的日程总数（不含已取消）", example = "12")
    private Long overlapCount;

    @Schema(description = "时间点日程数", example = "5")
    private Long pointCount;

    @Schema(description = "时间段日程数", example = "7")
    private Long periodCount;

    @Schema(description = "窗口内尚未结束的日程数", example = "4")
    private Long openCount;

    /**
     * 便捷构造。
     */
    public static ForayScheduleSummaryRespVO of(LocalDateTime rangeStart, LocalDateTime rangeEnd) {
        ForayScheduleSummaryRespVO respVO = new ForayScheduleSummaryRespVO();
        respVO.setRangeStart(rangeStart);
        respVO.setRangeEnd(rangeEnd);
        respVO.setOverlapCount(0L);
        respVO.setPointCount(0L);
        respVO.setPeriodCount(0L);
        respVO.setOpenCount(0L);
        return respVO;
    }

    /**
     * 有效状态（正常）的口径常量，供调用方避免魔法值。
     */
    public Integer effectiveStatus() {
        return ForayScheduleStatusEnum.NORMAL.getValue();
    }

}