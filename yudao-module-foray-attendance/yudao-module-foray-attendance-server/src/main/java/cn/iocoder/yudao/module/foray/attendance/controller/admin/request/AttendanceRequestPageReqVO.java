package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 本人假勤申请分页 Request VO（OA-11a 契约 §4）。
 *
 * <p>不接受 userId 入参：本人分页强制按登录态过滤，猜别人的编号也没用。
 */
@Schema(description = "管理后台 - 假勤申请分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class AttendanceRequestPageReqVO extends PageParam {

    @Schema(description = "申请类型：LEAVE / CORRECTION", example = "LEAVE")
    private String type;

    @Schema(description = "状态：PENDING / APPROVED / REJECTED / WITHDRAWN", example = "PENDING")
    private String status;

}
