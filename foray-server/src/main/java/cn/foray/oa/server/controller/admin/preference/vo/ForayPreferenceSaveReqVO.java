package cn.foray.oa.server.controller.admin.preference.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 个性化偏好更新（部分更新）。
 *
 * <p>语义：<b>字段为 null = 这次不动它</b>。所以前端切换主题时只传 {@code theme} 即可，
 * 不需要先把整个对象读出来再整体写回——那样会把并发切换另一个标签页的结果覆盖掉。
 *
 * <p>两个 JSON 文本字段额外支持「清空」：传空字符串表示清空（写 NULL），
 * 因为 JSON 字段没有「合法的空值」可以用 null 表达（null 已经被「不修改」占用了）。
 */
@Schema(description = "管理后台 - Foray 个性化偏好更新 Request VO")
@Data
public class ForayPreferenceSaveReqVO {

    @Schema(description = "主题：dark / light；不传则不修改", example = "dark")
    @Size(max = 16, message = "主题长度不能超过 16")
    private String theme;

    @Schema(description = "信息密度：comfortable / compact；不传则不修改", example = "compact")
    @Size(max = 16, message = "信息密度长度不能超过 16")
    private String density;

    @Schema(description = "动效：full / reduced；不传则不修改", example = "reduced")
    @Size(max = 16, message = "动效长度不能超过 16")
    private String motion;

    @Schema(description = "工作台布局 JSON 文本；不传则不修改，传空串表示清空",
            example = "{\"cards\":[\"my-week\"]}")
    @Size(max = 20000, message = "工作台布局过大")
    private String workbenchLayout;

    @Schema(description = "通知偏好 JSON 文本；不传则不修改，传空串表示清空", example = "{\"notice\":true}")
    @Size(max = 4000, message = "通知偏好过大")
    private String noticePrefs;

}