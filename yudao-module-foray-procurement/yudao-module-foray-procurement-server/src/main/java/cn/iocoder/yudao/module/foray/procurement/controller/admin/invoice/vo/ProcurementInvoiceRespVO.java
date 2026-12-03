package cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 采购发票 Response VO
 *
 * 注意：不返回 fileUrl。需要下载时调用 {@code /download} 接口，由服务端做归属校验后返回字节流，
 * 避免 fileUrl 被当成公开直链分享出去。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购发票 Response VO")
@Data
public class ProcurementInvoiceRespVO {

    @Schema(description = "发票编号", example = "1024")
    private Long id;

    @Schema(description = "采购申请编号", example = "2048")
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

    @Schema(description = "文件名", example = "invoice.pdf")
    private String fileName;

    @Schema(description = "文件大小（字节）")
    private Long fileSize;

    @Schema(description = "文件类型", example = "application/pdf")
    private String contentType;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "创建时间", example = "2027-01-01 10:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime createTime;

}