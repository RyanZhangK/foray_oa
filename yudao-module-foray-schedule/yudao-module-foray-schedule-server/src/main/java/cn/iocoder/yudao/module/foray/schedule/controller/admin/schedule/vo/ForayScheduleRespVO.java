package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 日程响应 VO。
 *
 * <p>字段分三组：
 * <ul>
 *   <li><b>落库值</b>：startDate/startTime/endDate/endTime/precision/allDay，前端可直接编辑回填；</li>
 *   <li><b>派生值</b>：{@link #displayStatus} 由 status + 时间算出来，不落库；
 *       {@link #reminders} 来自独立提醒表，主表上不存在任何 notify 字段；</li>
 *   <li><b>权限值</b>：{@link #currentUserRole} / {@link #canEdit}，让前端不用自己再算一遍谁能改。</li>
 * </ul>
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程 Response VO")
public class ForayScheduleRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "需求评审")
    private String name;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "类型：1 时间点 / 2 时间段", example = "1")
    private Integer type;

    @Schema(description = "项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "开始日期", example = "2026-03-01")
    private LocalDate startDate;

    @Schema(description = "开始时刻")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime startTime;

    @Schema(description = "结束日期", example = "2026-03-01")
    private LocalDate endDate;

    @Schema(description = "结束时刻")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime endTime;

    @Schema(description = "开始时间（含日期，冗余给排序/区间判断）")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime startAt;

    @Schema(description = "结束时间（含日期）")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime endAt;

    @Schema(description = "是否全天", example = "true")
    private Boolean allDay;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻", example = "2")
    private Integer precision;

    @Schema(description = "状态：1 正常 / 2 已取消", example = "1")
    private Integer status;

    @Schema(description = "展示态：待进行 / 进行中 / 已结束 / 已取消（派生，不落库）", example = "进行中")
    private String displayStatus;

    @Schema(description = "优先级", example = "P1")
    private String priority;

    @Schema(description = "负责人用户编号", example = "1")
    private Long ownerUserId;

    @Schema(description = "排序", example = "0")
    private Integer sort;

    @Schema(description = "参与人列表")
    private List<Participant> participants;

    @Schema(description = "当前用户在该日程的角色：1 负责人 / 2 参与人 / 3 关注者 / null 管理员旁观")
    private Integer currentUserRole;

    @Schema(description = "当前用户是否可编辑", example = "true")
    private Boolean canEdit;

    @Schema(description = "提醒列表（独立子资源，主表无 notify 字段）")
    private List<Reminder> reminders;

    @Schema(description = "创建时间")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime createTime;

    @Data
    @Schema(description = "日程参与人")
    public static class Participant {

        @Schema(description = "用户编号", example = "1024")
        private Long userId;

        @Schema(description = "角色：1 负责人 / 2 参与人 / 3 关注者", example = "2")
        private Integer role;

        @Schema(description = "角色名称", example = "参与人")
        private String roleName;

        public static Participant of(Long userId, Integer role) {
            Participant participant = new Participant();
            participant.setUserId(userId);
            participant.setRole(role);
            ForayParticipantRoleEnum roleEnum = ForayParticipantRoleEnum.of(role);
            participant.setRoleName(roleEnum == null ? null : roleEnum.getName());
            return participant;
        }

    }

    @Data
    @Schema(description = "日程提醒（只读投影）")
    public static class Reminder {

        @Schema(description = "提醒编号", example = "1")
        private Long id;

        @Schema(description = "提前分钟数", example = "60")
        private Integer advanceMinutes;

        @Schema(description = "触发时刻")
        @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
        private LocalDateTime triggerTime;

        @Schema(description = "状态：0 待发送 / 1 发送中 / 2 已发送 / 3 发送失败 / 4 已取消", example = "0")
        private Integer status;

        @Schema(description = "已重试次数", example = "0")
        private Integer retryCount;

    }

    /**
     * 便捷构造：展示态由时间派生，避免前端各自算一遍导致口径不一致。
     *
     * <p>参数用毫秒而不是 {@code LocalDateTime}，是为了让「待进行 / 进行中 / 已结束」的判定
     * 只依赖边界数值，不受时区转换影响（见 {@code ForayDueRule#ZONE}）。
     */
    public static String displayStatus(Integer status, Long startMillis, Long endMillis, long nowMillis) {
        return ForayScheduleStatusEnum.derive(status, startMillis, endMillis, nowMillis);
    }

}