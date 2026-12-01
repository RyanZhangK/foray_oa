package cn.foray.oa.server.controller.admin.procurement.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 采购发票列表 Response VO。
 *
 * <p>{@code totalAmount} 由服务端对该采购单的发票金额求和后返回：
 * 前端不要再拿 {@code list} 自己加一遍——两处口径迟早会分叉，
 * 而且空列表时前端容易返回 {@code undefined} 而不是 {@code 0.00}。
 */
@Schema(description = "管理后台 - Foray 采购发票列表 Response VO")
@Data
public class ForayProcurementInvoiceListRespVO {

    @Schema(description = "发票列表，开票日期新的在前")
    private List<ForayProcurementInvoiceRespVO> list;

    @Schema(description = "合计金额", example = "2598.00")
    private BigDecimal totalAmount;

    @Schema(description = "发票张数", example = "2")
    private Integer count;

}