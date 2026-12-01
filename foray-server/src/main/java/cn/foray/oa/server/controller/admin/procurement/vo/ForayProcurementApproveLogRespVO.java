package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 采购单审批日志 Response VO。
 *
 * <p>字段口径：
 * <ul>
 *   <li>{@code operatorName} 由 Service 批量取用户补全；用户已离职或被删导致查不到时给 {@code null}，
 *       <b>不抛错</b>——历史日志不能因为人事变动而整条时间线打不开；</li>
 *   <li>{@code operateTime} 是时刻，统一转毫秒时间戳；</li>
 *   <li>{@code resultText} 是服务端给的中文文案，前端不要再自己维护一份映射。</li>
 * </ul>
 */
@Schema(description = "管理后台 - Foray 采购审批日志 Response VO")
@Data
public class ForayProcurementApproveLogRespVO {

    /** 结论：通过。 */
    public static final int RESULT_APPROVE = 1;
    /** 结论：退回。 */
    public static final int RESULT_REJECT = 2;
    /** 结论：取消（流程被撤销，非批复动作）。 */
    public static final int RESULT_CANCEL = 3;

    @Schema(description = "日志编号", example = "3")
    private Long id;

    @Schema(description = "采购单编号", example = "12")
    private Long procurementId;

    @Schema(description = "操作人编号", example = "285")
    private Long operatorId;

    @Schema(description = "操作人姓名；查不到时为空", example = "机械小王")
    private String operatorName;

    @Schema(description = "操作时间（毫秒时间戳）", example = "1796000000000")
    private Long operateTime;

    @Schema(description = "批复结论：1 通过 / 2 退回 / 3 取消", example = "1")
    private Integer result;

    @Schema(description = "批复结论文案", example = "通过")
    private String resultText;

    @Schema(description = "审批意见", example = "同意采购")
    private String comment;

    @Schema(description = "流程实例编号", example = "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d")
    private String processInstanceId;

    /**
     * 结论 → 中文文案。未知结论给 {@code null} 而不是「未知」：
     * 文案缺失比假文案更容易被发现，前端可以回落到原始数字。
     *
     * @param result 结论
     * @return 文案；未知结论返回 {@code null}
     */
    public static String resultText(Integer result) {
        if (result == null) {
            return null;
        }
        return switch (result) {
            case RESULT_APPROVE -> "通过";
            case RESULT_REJECT -> "退回";
            case RESULT_CANCEL -> "取消";
            default -> null;
        };
    }

}