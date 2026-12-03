package cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY;

/**
 * 采购发票保存 Request VO
 *
 * 注意：<b>没有 fileUrl / fileSize 字段</b>——文件地址只能由服务端在上传后写入，
 * 防止客户端把任意 URL（甚至外网链接）塞进发票记录。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购发票保存 Request VO")
@Data
public class ProcurementInvoiceSaveVO {

    /**
     * 发票编号；修改时必填，新增时忽略
     */
    @Schema(description = "发票编号", example = "1024")
    private Long id;

    @Schema(description = "采购申请编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long applicationId;

    @Schema(description = "发票类型", example = "2")
    private Integer invoiceType;

    @Schema(description = "发票号码", example = "12345678")
    private String invoiceNo;

    @Schema(description = "开票日期", example = "2027-01-01")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY)
    private LocalDate invoiceDate;

    @Schema(description = "发票金额", example = "3750.00")
    private BigDecimal amount;

    @Schema(description = "备注")
    private String remark;

}