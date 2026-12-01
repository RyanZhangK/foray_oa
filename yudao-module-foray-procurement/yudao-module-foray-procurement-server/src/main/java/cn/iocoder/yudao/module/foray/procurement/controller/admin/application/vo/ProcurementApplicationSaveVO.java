package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 采购申请保存请求（创建 = id 为空；修改 = 带 id）
 *
 * 安全约定：本 VO 不含 businessStatus / processInstanceId / totalAmount / applicationNo，
 * 这些字段全部由服务端维护，前端无法直写审批状态或伪造编号与金额。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请保存 Request VO")
@Data
public class ProcurementApplicationSaveVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "赛季，例如 2027 或 2027赛季", requiredMode = Schema.RequiredMode.REQUIRED, example = "2027赛季")
    private String season;

    @Schema(description = "一级分类", requiredMode = Schema.RequiredMode.REQUIRED, example = "标准件")
    private String category1;

    @Schema(description = "申请事由")
    private String remark;

    @Schema(description = "明细列表", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<ProcurementItemSaveVO> items;

}