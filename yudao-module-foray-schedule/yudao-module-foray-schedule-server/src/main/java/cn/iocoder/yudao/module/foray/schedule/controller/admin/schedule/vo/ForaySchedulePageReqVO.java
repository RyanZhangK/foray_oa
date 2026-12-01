package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 日程分页 VO（同时也是 Mapper 的动态 SQL 入参对象）。
 *
 * <p>{@code rangeStart / rangeEnd} 是<b>重叠</b>区间，不是「开始时间在区间内」：
 * 日历视图要看「这个月发生的事」，跨月的任务段必须出现，所以条件是
 * {@code start_time <= rangeEnd AND end_time >= rangeStart}。
 *
 * @author foray
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "管理后台 - 日程分页 Request VO")
public class ForaySchedulePageReqVO extends PageParam {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "标题（模糊匹配）", example = "评审")
    private String name;

    @Schema(description = "类型：1 时间点 / 2 时间段", example = "2")
    private Integer type;

    @Schema(description = "状态：1 正常 / 2 已取消", example = "1")
    private Integer status;

    @Schema(description = "项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "负责人用户编号", example = "1")
    private Long ownerUserId;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻", example = "2")
    private Integer precision;

    @Schema(description = "时间范围开始（与范围内的日程重叠即命中）", example = "2026-03-01 00:00:00")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime rangeStart;

    @Schema(description = "时间范围结束（与范围内的日程重叠即命中）", example = "2026-03-31 23:59:59")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime rangeEnd;

    /**
     * 是否只看我参与（含负责与参与，不含仅关注）的日程。
     */
    @Schema(description = "是否只看我参与的日程", example = "false")
    private Boolean mineOnly;

    /**
     * 把「只查我参与的」翻译成 Mapper 的可见范围参数：true 时收敛到当前用户，否则由服务层决定。
     */
    public Long resolveVisibleUserId(Long currentUserId, boolean admin, Long userId) {
        if (this.mineOnly != null && this.mineOnly) {
            // 「只看我的」优先级最高：即使传了 ownerUserId 也不许借它看别人的
            return currentUserId;
        }
        if (!admin) {
            // 非管理员：可见范围恒为本人，忽略前端传来的 ownerUserId，
            // 否则随便改个参数就能把别人的日程分页出来（IDOR）。
            return currentUserId;
        }
        return userId;
    }

    /**
     * 便于日志与测试判断「有没有传时间范围」。
     */
    public boolean hasRange() {
        return rangeStart != null || rangeEnd != null;
    }

}