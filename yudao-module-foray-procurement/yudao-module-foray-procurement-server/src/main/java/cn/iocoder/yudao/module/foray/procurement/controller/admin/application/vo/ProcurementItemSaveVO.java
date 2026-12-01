package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 采购申请明细的保存请求
 *
 * 安全约定：<b>本 VO 里没有 amount / totalAmount 字段</b>。
 * 金额固定由服务端用「单价 × 数量」计算，客户端即便塞了 amount 也会被忽略（Spring 绑定不到字段）。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请明细保存 Request VO")
@Data
public class ProcurementItemSaveVO {

    @Schema(description = "物资名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "伺服电机")
    private String materialName;

    @Schema(description = "规格型号", example = "1.5kW 220V")
    private String spec;

    @Schema(description = "单位", example = "台")
    private String unit;

    @Schema(description = "数量，最多 4 位小数", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private BigDecimal quantity;

    @Schema(description = "单价，最多 2 位小数", example = "1250.00")
    private BigDecimal unitPrice;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "排序", example = "1")
    private Integer sort;

}