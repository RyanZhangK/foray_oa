package cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 采购发票分页 Request VO
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购发票分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ProcurementInvoicePageReqVO extends PageParam {

    @Schema(description = "采购申请编号", example = "1024")
    private Long applicationId;

    @Schema(description = "发票类型", example = "2")
    private Integer invoiceType;

    @Schema(description = "发票号码", example = "12345678")
    private String invoiceNo;

}