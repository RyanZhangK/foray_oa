package cn.foray.oa.server.controller.admin.procurement.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 采购单分页 Request VO。
 *
 * <p>{@code leaderApproval} 是前端视角的三态，不是库里的单列：底层 {@code foray_procurement.leader_approval}
 * 是 {@code BIT(1) NOT NULL}（0 未批 / 1 已批），「退回」只体现在审批日志的 {@code result = 2} 上。
 * 所以三态在 Mapper 里由「审批位 + 最近一条审批日志」联合推导，见
 * {@code ForayProcurementMapper#selectPage}；这里只定义对外契约。
 */
@Schema(description = "管理后台 - Foray 采购单分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementPageReqVO extends PageParam {

    /** 组长审批三态：未批复（也没有被退回）。 */
    public static final int LEADER_APPROVAL_PENDING = 0;
    /** 组长审批三态：已通过。 */
    public static final int LEADER_APPROVAL_APPROVED = 1;
    /** 组长审批三态：最近一次结论是退回。 */
    public static final int LEADER_APPROVAL_REJECTED = 2;

    @Schema(description = "物资名称，模糊匹配", example = "M3508")
    private String name;

    @Schema(description = "赛季", example = "2027赛季")
    private String season;

    @Schema(description = "一级分类", example = "电机")
    private String category1;

    @Schema(description = "已采购", example = "false")
    private Boolean purchased;

    @Schema(description = "发票已开", example = "false")
    private Boolean invoiceDone;

    @Schema(description = "申请人（采购人）用户编号", example = "285")
    private Long purchaserUserId;

    @Schema(description = "组长审批状态：0 未批复 / 1 已通过 / 2 已退回", example = "1")
    @Min(value = LEADER_APPROVAL_PENDING, message = "组长审批状态只支持 0 未批复 / 1 已通过 / 2 已退回")
    @Max(value = LEADER_APPROVAL_REJECTED, message = "组长审批状态只支持 0 未批复 / 1 已通过 / 2 已退回")
    private Integer leaderApproval;

    @Schema(description = "只看待组长审批的采购单（等价于 leaderApproval = 0）", example = "true")
    private Boolean approvePending;

    @Schema(description = "数据权限：可见的部门编号集合（服务层填充）", hidden = true)
    private java.util.List<Long> visibleDeptIds;

}
