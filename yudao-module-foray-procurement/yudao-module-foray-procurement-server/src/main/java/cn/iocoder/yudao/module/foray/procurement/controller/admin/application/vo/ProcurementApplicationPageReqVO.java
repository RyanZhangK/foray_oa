package cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.util.date.DateUtils.FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND;

/**
 * 采购申请分页请求
 *
 * 数据范围：不传 startUserId 时返回「全部可见数据」，但 Controller 会按权限自动收窄——
 * 只有拥有 {@code foray:procurement:query} 的人才能看别人的单子，其他人只能看自己发起的。
 *
 * @author foray
 */
@Schema(description = "管理后台 - 采购申请分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class ProcurementApplicationPageReqVO extends PageParam {

    @Schema(description = "采购编号", example = "2027-BZJ-0001")
    private String applicationNo;

    @Schema(description = "赛季", example = "2027")
    private String season;

    @Schema(description = "一级分类", example = "标准件")
    private String category1;

    @Schema(description = "业务状态（旧客户端单值参数）", example = "0")
    private Integer businessStatus;

    @Schema(description = "业务状态列表（多选，0..7；运行时保持兼容）", example = "1,2")
    private java.util.List<Integer> businessStatuses;

    @Schema(description = "发起人用户编号", example = "1024")
    private Long startUserId;

    @Schema(description = "创建时间")
    @DateTimeFormat(pattern = FORMAT_YEAR_MONTH_DAY_HOUR_MINUTE_SECOND)
    private LocalDateTime[] createTime;

}