package cn.foray.oa.server.controller.admin.legacy.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 旧门户只读探针的响应。
 *
 * <p>这个 VO 是**给旧门户的代码看的**，不是给人看的：旧门户拿到 {@code readOnly: true}
 * 就把写入入口置灰，拿到 {@code false} 就什么都不做。
 *
 * <p>所以 {@code reason} 必须是一句可以直接展示的中文，旧门户不要自己拼接——
 * 否则两边的措辞会分叉，用户看到两套说法。
 */
@Schema(description = "旧门户只读探针 - 响应")
@Data
public class ForayLegacyReadonlyRespVO {

    @Schema(description = "是否应只读：true 表示该用户已切到新系统，旧门户必须禁用写入", example = "true")
    private Boolean readOnly;

    @Schema(description = "该用户在新系统里的编号；未找到该用户时为 null", example = "285")
    private Long forayUserId;

    @Schema(description = "直接给用户看的一句话", example = "你已迁移到新 OA，旧门户只读。请到新系统继续操作。")
    private String reason;

    @Schema(description = "切流批次号，便于排查", example = "rel-1")
    private String batchNo;
}