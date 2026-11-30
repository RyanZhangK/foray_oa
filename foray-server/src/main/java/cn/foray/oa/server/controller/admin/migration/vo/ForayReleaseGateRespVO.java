package cn.foray.oa.server.controller.admin.migration.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 上线准入检查响应。
 *
 * <p>它回答的是 {@code plan.md} 阶段 5 的门槛问题：**现在能不能切流**。
 * 门槛来自第 7 节第 1 条——「差异清单为空或逐条签认才允许切流」，不是「迁移跑完就行」。
 *
 * <p>刻意做成只读：准入判断不该有副作用，也不该提供「一键放行」——
 * 放行的方式是把剩下的条目签认掉，而不是把它标记成通过。
 */
@Schema(description = "管理后台 - Foray 上线准入检查 Response VO")
@Data
public class ForayReleaseGateRespVO {

    @Schema(description = "是否允许切流：所有阻断项都为 0 才为 true")
    private Boolean ready;

    @Schema(description = "阻断项数量（未通过的非提示项个数）")
    private Integer blockingCount;

    @Schema(description = "逐项检查结果")
    private List<Gate> gates;

    @Schema(description = "采样时刻，便于前端判断新鲜度")
    private Long sampledAt;

    @Schema(description = "管理后台 - 单项准入检查")
    @Data
    public static class Gate implements Serializable {

        @Schema(description = "检查项标识，小写下划线", example = "unresolved_issues")
        private String key;

        @Schema(description = "检查项名称", example = "迁移人工确认条目已清零")
        private String label;

        @Schema(description = "当前数值", example = "5")
        private Long value;

        @Schema(description = "通过阈值说明", example = "= 0")
        private String expected;

        @Schema(description = "是否通过")
        private Boolean passed;

        @Schema(description = "是否阻断切流。提示项（如回滚演练）不通过只提醒，不拦")
        private Boolean blocking;

        @Schema(description = "不通过时给运维的下一步，通过时为空")
        private String hint;
    }

}