package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 采购对账 Response VO（OA-06）。
 *
 * <p>只读核验 BPM 真值并修正本地可确定的偏差：不创建流程实例、不改金额、不绕过 owner/状态校验；
 * 有歧义只报告不写库。{@code checked = repaired + unchanged + unknown + conflicts}。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购对账 Response VO")
@Data
public class ProcurementReconcileRespVO {

    @Schema(description = "本次扫描记录数", example = "3")
    private Integer checked;

    @Schema(description = "修复（dryRun 时为计划修复）记录数", example = "1")
    private Integer repaired;

    @Schema(description = "一致、无需变更的记录数", example = "1")
    private Integer unchanged;

    @Schema(description = "BPM 查无或查询失败、无法判断的记录数", example = "0")
    private Integer unknown;

    @Schema(description = "冲突/歧义/孤儿实例等只报告不写的记录数", example = "1")
    private Integer conflicts;

    @Schema(description = "未扫描的剩余候选记录数（>0 表示还有剩余）", example = "0")
    private Integer remaining;

    @Schema(description = "逐条结果")
    private List<Item> items = new ArrayList<>();

    /**
     * 对账结果编码。
     */
    public static final String RESULT_REPAIRED = "REPAIRED";
    public static final String RESULT_UNCHANGED = "UNCHANGED";
    public static final String RESULT_UNKNOWN = "UNKNOWN";
    public static final String RESULT_AMBIGUOUS = "AMBIGUOUS";
    public static final String RESULT_ORPHAN_BPM_INSTANCE = "ORPHAN_BPM_INSTANCE";
    public static final String RESULT_CONFLICT = "CONFLICT";

    @Schema(description = "单条对账结果")
    @Data
    public static class Item {

        @Schema(description = "申请编号", example = "1024")
        private Long id;

        @Schema(description = "采购编号")
        private String applicationNo;

        @Schema(description = "本地业务状态（对账前）", example = "1")
        private Integer fromStatus;

        @Schema(description = "目标业务状态（修复后或保持同 fromStatus）", example = "2")
        private Integer toStatus;

        @Schema(description = "本地流程实例编号（对账前）")
        private String processInstanceId;

        @Schema(description = "BPM 对应的流程实例编号")
        private String bpmProcessInstanceId;

        @Schema(description = "BPM 流程实例状态")
        private Integer bpmStatus;

        @Schema(description = "结果编码：REPAIRED / UNCHANGED / UNKNOWN / AMBIGUOUS / ORPHAN_BPM_INSTANCE / CONFLICT")
        private String result;

        @Schema(description = "说明")
        private String message;

    }

}
