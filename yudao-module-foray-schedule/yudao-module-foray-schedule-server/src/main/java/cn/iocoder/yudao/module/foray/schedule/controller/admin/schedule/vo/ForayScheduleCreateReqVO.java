package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.framework.common.validation.InEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程创建 VO。
 *
 * <p>入参分「日期 + 可选时刻」两段，而不是直接收两个 {@link LocalDateTime}：
 * 纯日期日程（只关心哪一天）与精确时刻日程（关心几点几分）共用同一套字段，
 * 由 {@code precision} 决定 {@code time} 是否参与计算。前端只需要传它知道的东西。
 *
 * <p>注意这里<b>没有</b> notify / remind / 提醒相关字段——提醒走独立子资源
 * （{@code /foray/schedule/reminder}），主表不接受提醒参数，避免两处真值。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程创建 Request VO")
public class ForayScheduleCreateReqVO {

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "需求评审")
    @NotBlank(message = "标题不能为空")
    @Size(max = 200, message = "标题长度不能超过 200 个字符")
    private String name;

    @Schema(description = "描述", example = "确认二期范围")
    @Size(max = 1000, message = "描述长度不能超过 1000 个字符")
    private String description;

    @Schema(description = "类型：1 时间点 / 2 时间段", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "类型不能为空")
    @InEnum(ForayScheduleTypeEnum.class)
    private Integer type;

    @Schema(description = "项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "开始日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-03-01")
    @NotNull(message = "开始日期不能为空")
    private LocalDate startDate;

    @Schema(description = "开始时刻（精确时刻精度时必填；跨天时取结束日当天）", example = "2026-03-01T09:00:00")
    private LocalDateTime startTime;

    @Schema(description = "结束日期（时间段必填；时间点留空即等于开始日期）", example = "2026-03-01")
    private LocalDate endDate;

    @Schema(description = "结束时刻（可为空；结束时刻早于开始时刻时自动顺延次日）", example = "2026-03-01T10:00:00")
    private LocalDateTime endTime;

    @Schema(description = "是否全天（留空按精度推断：纯日期为 true）", example = "true")
    private Boolean allDay;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻，留空默认精确时刻", example = "2")
    @InEnum(ForayTimePrecisionEnum.class)
    private Integer precision;

    @Schema(description = "优先级：P0/P1/P2/P3", example = "P1")
    @Size(max = 8, message = "优先级长度不能超过 8 个字符")
    private String priority;

    @Schema(description = "负责人用户编号（留空则为当前登录用户）", example = "1")
    private Long ownerUserId;

    @Schema(description = "排序", example = "0")
    private Integer sort;

    /**
     * 参与人列表。负责人由 {@code ownerUserId} 表达，这里的角色不能是 OWNER，
     * 避免「一个日程两个负责人」这种自相矛盾的数据。
     */
    @Schema(description = "参与人列表（角色仅 参与人/关注者）")
    @Valid
    private List<Participant> participants;

    @Data
    @Schema(description = "参与人")
    public static class Participant {

        @Schema(description = "用户编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
        @NotNull(message = "参与人用户编号不能为空")
        private Long userId;

        @Schema(description = "角色：2 参与人 / 3 关注者", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
        @NotNull(message = "参与人角色不能为空")
        @InEnum(ForayParticipantRoleEnum.class)
        private Integer role;

    }

}