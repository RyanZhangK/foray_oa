package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 采购申请明细 Response VO
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请明细 Response VO")
@Data
public class ProcurementItemRespVO {

    @Schema(description = "明细编号", example = "1024")
    private Long id;

    @Schema(description = "申请编号", example = "2048")
    private Long applicationId;

    @Schema(description = "物资名称", example = "伺服电机")
    private String materialName;

    @Schema(description = "规格型号")
    private String spec;

    @Schema(description = "单位")
    private String unit;

    @Schema(description = "数量", example = "3")
    private BigDecimal quantity;

    @Schema(description = "单价", example = "1250.00")
    private BigDecimal unitPrice;

    @Schema(description = "金额（服务端计算）", example = "3750.00")
    private BigDecimal amount;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "排序")
    private Integer sort;

}