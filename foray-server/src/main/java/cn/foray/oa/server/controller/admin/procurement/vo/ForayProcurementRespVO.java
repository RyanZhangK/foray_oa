package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 采购单 Response VO。
 *
 * <p>{@code canApprove} 是给前端点按钮用的展示语义，真正的校验仍在服务端；
 * 不要把「前端禁用」当成权限控制。
 */
@Schema(description = "管理后台 - Foray 采购单 Response VO")
@Data
public class ForayProcurementRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "物资名称", example = "M3508 电机")
    private String name;

    @Schema(description = "购物链接")
    private String purchaseLink;

    @Schema(description = "用途说明")
    private String purpose;

    @Schema(description = "组长批复", example = "false")
    private Boolean leaderApproval;

    @Schema(description = "组长审批三态：0 未批复 / 1 已通过 / 2 已退回（由审批位与最近一条审批日志推导）", example = "2")
    private Integer leaderApprovalStatus;

    @Schema(description = "是否待组长批复（等价于 leaderApprovalStatus = 0）", example = "false")
    private Boolean approvePending;

    @Schema(description = "已采购", example = "false")
    private Boolean purchased;

    @Schema(description = "发票已开", example = "false")
    private Boolean invoiceDone;

    @Schema(description = "赛季", example = "2027赛季")
    private String season;

    @Schema(description = "一级分类", example = "电机")
    private String category1;

    @Schema(description = "二级分类")
    private String category2;

    @Schema(description = "采购编号", example = "2027-DJ-0001")
    private String code;

    @Schema(description = "采购日期", example = "2026-11-29")
    private LocalDate purchaseDate;

    @Schema(description = "单价", example = "1299.00")
    private BigDecimal unitPrice;

    @Schema(description = "数量", example = "2.00")
    private BigDecimal quantity;

    @Schema(description = "总价快照", example = "2598.00")
    private BigDecimal totalPrice;

    @Schema(description = "采购人用户编号", example = "1")
    private Long purchaserUserId;

    @Schema(description = "采购人姓名", example = "张远航")
    private String purchaserName;

    @Schema(description = "申请组部门编号", example = "[155]")
    private List<Long> groupDeptIds;

    @Schema(description = "申请组名称", example = "[\"机械组\"]")
    private List<String> groupNames;

    @Schema(description = "图片补充附件编号")
    private List<Long> attachmentFileIds;

    @Schema(description = "发票文件编号")
    private List<Long> invoiceFileIds;

    @Schema(description = "发票明细（按该采购单的发票表返回，开票日期新的在前）")
    private List<ForayProcurementInvoiceRespVO> invoices;

    @Schema(description = "当前登录人能否审批这张单", example = "true")
    private Boolean canApprove;

    @Schema(description = "来源：旧飞书记录编号；为空表示新系统内新建", example = "recmc-proj-001")
    private String legacyId;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

}
