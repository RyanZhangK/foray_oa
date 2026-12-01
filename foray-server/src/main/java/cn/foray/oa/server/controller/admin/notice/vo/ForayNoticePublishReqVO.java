package cn.foray.oa.server.controller.admin.notice.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 通知发布请求。
 */
@Schema(description = "管理后台 - Foray 通知发布 Request VO")
@Data
public class ForayNoticePublishReqVO {

    @Schema(description = "标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "本周六停电检修")
    @NotBlank(message = "通知标题不能为空")
    @Size(max = 200, message = "通知标题不能超过 200 字")
    private String title;

    @Schema(description = "正文（纯文本；前端按需换行展示）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "9:00-17:00 全楼停电，网关与门禁不可用。")
    @NotBlank(message = "通知正文不能为空")
    @Size(max = 20000, message = "通知正文不能超过 20000 字")
    private String content;

    @Schema(description = "范围类型：1 全队 / 2 按组", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
    @NotNull(message = "通知范围不能为空")
    @Min(value = 1, message = "通知范围取值非法")
    @Max(value = 2, message = "通知范围取值非法")
    private Integer scopeType;

    @Schema(description = "组对应的部门编号列表（scopeType=2 时必填；须全部在调用者可见范围内）",
            example = "[155,158]")
    private List<Long> scopeDeptIds;

}