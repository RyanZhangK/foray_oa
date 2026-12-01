package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 采购申请进阶操作 Request VO（完成采购 / 关闭 / 取消）
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请状态流转 Request VO")
@Data
public class ProcurementApplicationUpdateStatusReqVO {

    @Schema(description = "申请编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "说明")
    private String reason;

    @Schema(description = "明细编号列表（保留的明细，其余删除）")
    private List<Long> itemIds;

}