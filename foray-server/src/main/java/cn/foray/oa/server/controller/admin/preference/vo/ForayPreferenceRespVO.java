package cn.foray.oa.server.controller.admin.preference.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 个性化偏好响应。
 *
 * <p>永远有值：没有落库记录时返回默认（theme=dark、density=comfortable、motion=full、
 * 布局为空）。前端因此不需要再写一份默认值，两边各存一份默认值迟早会不一样。
 */
@Schema(description = "管理后台 - Foray 个性化偏好 Response VO")
@Data
public class ForayPreferenceRespVO {

    @Schema(description = "主题：dark / light", requiredMode = Schema.RequiredMode.REQUIRED, example = "dark")
    private String theme;

    @Schema(description = "信息密度：comfortable / compact", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "comfortable")
    private String density;

    @Schema(description = "动效：full / reduced", requiredMode = Schema.RequiredMode.REQUIRED, example = "full")
    private String motion;

    @Schema(description = "工作台布局（JSON 文本，前端自己的结构；从未配置为 null）",
            example = "{\"cards\":[\"my-week\",\"todo\"]}")
    private String workbenchLayout;

    @Schema(description = "通知偏好（JSON 文本；从未配置为 null）", example = "{\"notice\":true}")
    private String noticePrefs;

    @Schema(description = "是否已有落库记录；false 表示当前返回的是默认值",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean stored;

}