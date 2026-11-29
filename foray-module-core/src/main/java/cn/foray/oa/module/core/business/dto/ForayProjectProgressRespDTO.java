package cn.foray.oa.module.core.business.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;

/**
 * 项目完成度摘要。
 *
 * <p>零分母时 {@link #percent} 为 {@code null}、{@link #display} 为「暂无事项」，
 * 前端据此渲染提示文案而不是 0% 进度条（0% 会被误读成「全都延期」）。
 */
@Schema(description = "项目完成度摘要")
@Data
public class ForayProjectProgressRespDTO implements Serializable {

    @Schema(description = "项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "已完成事项数（验收通过）", example = "3")
    private Integer done;

    @Schema(description = "有效事项数（排除验收取消）", example = "5")
    private Integer total;

    @Schema(description = "整数百分比，零分母时为 null", example = "60")
    private Integer percent;

    @Schema(description = "展示文案：百分比或「暂无事项」", example = "60%")
    private String display;

    /**
     * 是否没有任何有效事项。
     */
    public boolean isEmpty() {
        return total == null || total == 0;
    }

}