package cn.foray.oa.module.core.business.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 事项截止与临期摘要。
 *
 * <p>三个布尔值互斥关系：{@code overdue} 与 {@code dueSoon} 不会同时为 true
 * （临期要求尚未逾期），且两者都只在事项仍在进行中时才可能为 true，
 * 口径见 {@link cn.foray.oa.module.core.business.ForayDueRule}。
 */
@Schema(description = "事项截止与临期摘要")
@Data
public class ForayTaskDueRespDTO implements Serializable {

    @Schema(description = "事项编号", example = "2048")
    private Long taskId;

    @Schema(description = "原始截止时刻（精确时刻精度时的落库值）")
    private LocalDateTime dueTime;

    @Schema(description = "截止边界（epoch 毫秒），纯日期取次日 00:00 Asia/Shanghai", example = "1798761600000")
    private Long dueBoundary;

    @Schema(description = "是否逾期", example = "false")
    private Boolean overdue;

    @Schema(description = "是否临期（72 小时内）", example = "true")
    private Boolean dueSoon;

    @Schema(description = "是否参与逾期/临期统计（执行中且未验收关闭）", example = "true")
    private Boolean open;

}