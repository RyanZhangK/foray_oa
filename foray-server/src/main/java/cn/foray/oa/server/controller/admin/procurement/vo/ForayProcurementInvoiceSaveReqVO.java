package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采购发票 Save Req VO。
 *
 * <p>只有 {@code procurementId} 和 {@code amount} 是必填：一张发票至少要知道挂在哪张采购单下、
 * 多少钱；票号 / 开票日期 / 扫描件都是可以后补的，强行必填只会逼调用方填假值。
 */
@Schema(description = "管理后台 - Foray 采购发票 Save Req VO")
@Data
public class ForayProcurementInvoiceSaveReqVO {

    @Schema(description = "采购单编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    @NotNull(message = "采购单编号不能为空")
    private Long procurementId;

    @Schema(description = "发票号码", example = "0321901234")
    @Size(max = 64, message = "发票号码长度不能超过 64 个字符")
    private String invoiceNo;

    @Schema(description = "发票金额", requiredMode = Schema.RequiredMode.REQUIRED, example = "2598.00")
    @NotNull(message = "发票金额不能为空")
    @DecimalMin(value = "0.00", inclusive = false, message = "发票金额必须大于 0")
    private BigDecimal amount;

    @Schema(description = "开票日期（纯日期）", example = "2026-11-29")
    private LocalDate issuedDate;

    @Schema(description = "发票扫描件编号（infra_file.id）", example = "88")
    private Long fileId;

    @Schema(description = "备注", example = "已交财务")
    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remark;

}