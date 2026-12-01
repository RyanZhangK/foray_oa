package cn.foray.oa.server.controller.admin.audit.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 操作审计分页 Request VO。
 */
@Schema(description = "管理后台 - Foray 操作审计分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAuditLogPageReqVO extends PageParam {

    @Schema(description = "动作标识，精确匹配（如 procurement.leader_approval）", example = "notice.publish")
    private String action;

    @Schema(description = "目标类型，精确匹配", example = "notice")
    private String targetType;

    @Schema(description = "操作者用户编号", example = "285")
    private Long operatorId;

    @Schema(description = "操作时间起（含），ISO 日期时间", example = "2026-11-01T00:00:00")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime beginTime;

    @Schema(description = "操作时间止（含），ISO 日期时间", example = "2026-11-30T23:59:59")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime endTime;

}