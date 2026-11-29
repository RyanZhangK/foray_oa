package cn.foray.oa.server.controller.admin.procurement.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 采购单分页 Request VO。
 */
@Schema(description = "管理后台 - Foray 采购单分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProcurementPageReqVO extends PageParam {

    @Schema(description = "物资名称，模糊匹配", example = "M3508")
    private String name;

    @Schema(description = "赛季", example = "2027赛季")
    private String season;

    @Schema(description = "一级分类", example = "电机")
    private String category1;

    @Schema(description = "已采购", example = "false")
    private Boolean purchased;

    @Schema(description = "发票已开", example = "false")
    private Boolean invoiceDone;

    @Schema(description = "数据权限：可见的部门编号集合（服务层填充）", hidden = true)
    private java.util.List<Long> visibleDeptIds;

}
