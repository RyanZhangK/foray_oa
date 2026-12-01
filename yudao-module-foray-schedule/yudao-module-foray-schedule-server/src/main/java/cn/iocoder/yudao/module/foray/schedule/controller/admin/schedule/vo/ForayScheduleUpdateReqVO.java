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
 * 日程更新 VO。
 *
 * <p><b>全量覆盖语义</b>：一次更新就是一次完整的「这张日程现在是什么样」，
 * 日期/时刻四件套要么全给、要么按「保留原值」处理（全空时沿用库里的日期与时刻）；
 * {@code participants} 非 null 时整体替换参与人列表，null 表示不动。
 *
 * <p>这里同样刻意<b>不含</b> notify 字段：提醒是子资源，改日程只负责改时间，
 * 时间一变由服务层统一重建提醒，不给前端「只改提醒不改时间」的空子。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程更新 Request VO")
public class ForayScheduleUpdateReqVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "编号不能为空")
    private Long id;

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "需求评审")
    @NotBlank(message = "标题不能为空")
    @Size(max = 200, message = "标题长度不能超过 200 个字符")
    private String name;

    @Schema(description = "描述")
    @Size(max = 1000, message = "描述长度不能超过 1000 个字符")
    private String description;

    @Schema(description = "类型：1 时间点 / 2 时间段", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "类型不能为空")
    @InEnum(ForayScheduleTypeEnum.class)
    private Integer type;

    @Schema(description = "项目编号")
    private Long projectId;

    @Schema(description = "开始日期（留空沿用原值）")
    private LocalDate startDate;

    @Schema(description = "开始时刻（留空沿用原值）")
    private LocalDateTime startTime;

    @Schema(description = "结束日期（留空沿用原值）")
    private LocalDate endDate;

    @Schema(description = "结束时刻（留空沿用原值）")
    private LocalDateTime endTime;

    @Schema(description = "是否全天（留空按精度推断）")
    private Boolean allDay;

    @Schema(description = "时间精度：1 纯日期 / 2 精确时刻（留空沿用原值）")
    @InEnum(ForayTimePrecisionEnum.class)
    private Integer precision;

    @Schema(description = "优先级")
    @Size(max = 8, message = "优先级长度不能超过 8 个字符")
    private String priority;

    @Schema(description = "负责人用户编号（留空沿用原值）")
    private Long ownerUserId;

    @Schema(description = "排序")
    private Integer sort;

    @Schema(description = "参与人列表（为 null 表示不修改）")
    @Valid
    private List<ForayScheduleCreateReqVO.Participant> participants;

    @Schema(description = "备注原因（可选，仅用于审计日志）")
    @Size(max = 200, message = "备注原因长度不能超过 200 个字符")
    private String changeReason;

}