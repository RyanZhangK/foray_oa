package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;
import static cn.iocoder.yudao.framework.common.util.date.DateUtils.TIME_ZONE_DEFAULT;

/**
 * 采购申请 Response VO
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请 Response VO")
@Data
public class ProcurementApplicationRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "采购编号", example = "2027-BZJ-0001")
    private String applicationNo;

    @Schema(description = "赛季", example = "2027")
    private String season;

    @Schema(description = "一级分类", example = "标准件")
    private String category1;

    @Schema(description = "申请事由")
    private String remark;

    @Schema(description = "合计金额（服务端汇总）", example = "3750.00")
    private BigDecimal totalAmount;

    @Schema(description = "业务状态", example = "0")
    private Integer businessStatus;

    @Schema(description = "发起人用户编号", example = "1024")
    private Long startUserId;

    @Schema(description = "部门编号", example = "100")
    private Long deptId;

    @Schema(description = "审批人（部门负责人）用户编号", example = "2048")
    private Long deptLeaderUserId;

    @Schema(description = "流程实例编号")
    private String processInstanceId;

    @Schema(description = "终结原因")
    private String reason;

    @Schema(description = "创建时间", example = "2027-01-01 10:00:00")
    @JsonFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND, timezone = TIME_ZONE_DEFAULT)
    private LocalDateTime createTime;

    @Schema(description = "明细列表")
    private List<ProcurementItemRespVO> items;

}