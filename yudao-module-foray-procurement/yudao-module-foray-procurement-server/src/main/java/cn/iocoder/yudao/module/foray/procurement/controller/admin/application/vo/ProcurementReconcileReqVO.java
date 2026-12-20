package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 采购对账 Request VO（OA-06）。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购对账 Request VO")
@Data
public class ProcurementReconcileReqVO {

    @Schema(description = "只对账该采购申请；不传则扫描在途 / 占位 / 可疑记录（分页有界）", example = "1024")
    private Long id;

    @Schema(description = "true 时只报告不写库；默认 false 执行修复", example = "false")
    private Boolean dryRun;

}
