package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo;

import cn.iocoder.yudao.framework.common.validation.InEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 日程参与人批量更新 VO（整体替换语义）。
 *
 * <p>单独开一个接口，是因为「改参与人」与「改时间」是两个不同的权限面：
 * 改时间会重建提醒，改参与人只影响可见范围与提醒收件人。
 *
 * @author foray
 */
@Data
@Schema(description = "管理后台 - 日程参与人更新 Request VO")
public class ForayScheduleParticipantUpdateReqVO {

    @Schema(description = "日程编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "日程编号不能为空")
    private Long scheduleId;

    @Schema(description = "负责人用户编号（必填且必须出现在 participants 中）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1")
    @NotNull(message = "负责人不能为空")
    private Long ownerUserId;

    @Schema(description = "参与人列表（整体替换；空列表表示只保留负责人）")
    @Valid
    @NotEmpty(message = "参与人列表不能为空")
    private List<ForayScheduleCreateReqVO.Participant> participants;

    @Schema(description = "角色", example = "2")
    @InEnum(ForayParticipantRoleEnum.class)
    private Integer role;

}