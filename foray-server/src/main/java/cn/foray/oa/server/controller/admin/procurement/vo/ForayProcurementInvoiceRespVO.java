package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采购发票 Response VO。
 *
 * <p>{@code issuedDate} 刻意保留 {@link LocalDate}：开票日期是纯日期，
 * 出参按框架默认序列化成 {@code [2019, 1, 1]} 三元数组；
 * 而 {@code createTime} 是时刻，按项目统一口径转成毫秒时间戳（见 Service 里的转换）。
 */
@Schema(description = "管理后台 - Foray 采购发票 Response VO")
@Data
public class ForayProcurementInvoiceRespVO {

    @Schema(description = "发票编号", example = "1")
    private Long id;

    @Schema(description = "采购单编号", example = "12")
    private Long procurementId;

    @Schema(description = "发票号码", example = "0321901234")
    private String invoiceNo;

    @Schema(description = "发票金额", example = "2598.00")
    private BigDecimal amount;

    @Schema(description = "开票日期（纯日期）", example = "2026-11-29")
    private LocalDate issuedDate;

    @Schema(description = "发票扫描件编号（infra_file.id），未上传为空", example = "88")
    private Long fileId;

    @Schema(description = "备注", example = "已交财务")
    private String remark;

    @Schema(description = "录入时间（毫秒时间戳）", example = "1796000000000")
    private Long createTime;

}