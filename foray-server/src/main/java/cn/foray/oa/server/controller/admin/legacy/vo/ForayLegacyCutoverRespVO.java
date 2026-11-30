package cn.foray.oa.server.controller.admin.legacy.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 切流台账的一行（给运维看的）。
 *
 * <p>与探针 VO 的区别：探针回答「这个人现在该不该只读」，
 * 台账回答「这个人被切过几次、每次之前是什么状态」。前者给机器，后者给人。
 */
@Schema(description = "切流台账 - 行")
@Data
public class ForayLegacyCutoverRespVO {

    @Schema(description = "台账行编号", example = "12")
    private Long id;

    @Schema(description = "用户编号", example = "285")
    private Long userId;

    @Schema(description = "用户名（便于认人）", example = "mec001")
    private String username;

    @Schema(description = "昵称", example = "机械小王")
    private String nickname;

    @Schema(description = "本次是否已切", example = "true")
    private Boolean cutover;

    @Schema(description = "上一次的状态；首条为 null", example = "false")
    private Boolean prevCutover;

    @Schema(description = "批次号", example = "rel-1")
    private String batchNo;

    @Schema(description = "说明", example = "2026-12 第一批试行")
    private String note;

    @Schema(description = "记录时间（毫秒时间戳）", example = "1796043364569")
    private Long createTime;

    @Schema(description = "反悔演练的一步结果")
    @Data
    public static class RehearseStep {

        @Schema(description = "这一步回退了谁", example = "285")
        private Long userId;

        @Schema(description = "回退到哪个状态", example = "false")
        private Boolean restoredTo;

        @Schema(description = "这一步有没有真的改动（此人当前已是目标状态时为空操作）", example = "true")
        private Boolean changed;
    }

    @Schema(description = "反悔演练整体结果")
    @Data
    public static class RehearseRespVO {

        @Schema(description = "请求的批次号", example = "rel-1")
        private String batchNo;

        @Schema(description = "请求回退几步", example = "3")
        private Integer requested;

        @Schema(description = "实际回退了几步", example = "2")
        private Integer reverted;

        @Schema(description = "逐步结果")
        private List<RehearseStep> steps;

        @Schema(description = "还剩下多少个处于已切状态的用户（回退完之后的余量）", example = "5")
        private Integer remaining;
    }
}