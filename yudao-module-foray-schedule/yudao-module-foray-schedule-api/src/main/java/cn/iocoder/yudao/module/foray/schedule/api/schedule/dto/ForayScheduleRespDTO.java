package cn.iocoder.yudao.module.foray.schedule.api.schedule.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程 DTO（供其它 foray 模块只读引用）。
 *
 * <p>刻意不包含任何 {@code notify / remind} 字段：提醒是独立表
 * {@code foray_schedule_reminder} 的外挂语义，日程主表只表达时间与参与人。
 *
 * @author foray
 */
@Data
public class ForayScheduleRespDTO implements Serializable {

    private Long id;

    /**
     * 类型：1 时间点 / 2 时间段
     */
    private Integer type;

    private String name;

    private String description;

    /**
     * 项目编号（外部引用）
     */
    private Long projectId;

    /**
     * 开始时间
     */
    private LocalDateTime startTime;

    /**
     * 结束时间（POINT 与开始相同；PERIOD 必填）
     */
    private LocalDateTime endTime;

    /**
     * 是否全天
     */
    private Boolean allDay;

    /**
     * 时间精度：1 纯日期 / 2 精确时刻
     */
    private Integer precision;

    /**
     * 状态：1 正常 / 2 已取消
     */
    private Integer status;

    /**
     * 优先级
     */
    private String priority;

    /**
     * 参与者用户编号（含负责人）
     */
    private List<Long> participantUserIds;

    /**
     * 负责人用户编号
     */
    private Long ownerUserId;

}