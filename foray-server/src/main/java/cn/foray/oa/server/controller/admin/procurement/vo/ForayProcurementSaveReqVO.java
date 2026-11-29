package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 采购单新增 / 修改 Request VO。
 *
 * <p>{@code code} 不出现在这里：编号由服务端在事务内取号生成，前端不允许指定。
 * {@code leaderApproval} 单独走审批端点，这里也不接受——
 * 混在通用保存里会让「组员改其它字段时顺手带上组长批复」成为可能。
 */
@Schema(description = "管理后台 - Foray 采购单新增/修改 Request VO")
@Data
public class ForayProcurementSaveReqVO {

    @Schema(description = "编号（修改时必填）", example = "1")
    private Long id;

    @Schema(description = "物资名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "M3508 电机")
    @NotBlank(message = "物资名称不能为空")
    private String name;

    @Schema(description = "购物链接", example = "https://shop.example.com/item/1")
    private String purchaseLink;

    @Schema(description = "用途说明", example = "底盘驱动")
    private String purpose;

    @Schema(description = "已采购", example = "false")
    private Boolean purchased;

    @Schema(description = "发票已开", example = "false")
    private Boolean invoiceDone;

    @Schema(description = "赛季", requiredMode = Schema.RequiredMode.REQUIRED, example = "2027赛季")
    @NotBlank(message = "赛季不能为空")
    private String season;

    @Schema(description = "一级分类", requiredMode = Schema.RequiredMode.REQUIRED, example = "电机")
    @NotBlank(message = "一级分类不能为空")
    private String category1;

    @Schema(description = "二级分类", example = "无刷电机")
    private String category2;

    @Schema(description = "采购日期（纯日期）", example = "2026-11-29")
    private LocalDate purchaseDate;

    @Schema(description = "单价", example = "1299.00")
    private BigDecimal unitPrice;

    @Schema(description = "数量，缺省 1", example = "2")
    private BigDecimal quantity;

    @Schema(description = "采购人用户编号", example = "1")
    private Long purchaserUserId;

    @Schema(description = "申请组部门编号（可多选，至少一个）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "[155]")
    @NotNull(message = "申请组别不能为空")
    private List<Long> groupDeptIds;

}
