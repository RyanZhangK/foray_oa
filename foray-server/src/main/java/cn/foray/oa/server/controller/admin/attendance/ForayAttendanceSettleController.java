package cn.foray.oa.server.controller.admin.attendance;

import cn.foray.oa.server.service.attendance.ForayAttendanceService;
import cn.foray.oa.server.service.job.ForayAttendanceSettleJobService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 考勤周结算（手动补算）。
 *
 * <p>为什么要有这个端点：定时任务在周一 00:00 跑，一旦那一分钟服务在重启、或者数据库连不上，
 * 上周的账就没人补了。而结算本身是幂等的（只写绝对值），所以「再跑一次」永远是安全的操作——
 * 与其让人等一周，不如给维护员一个可以随时按下去的按钮。
 */
@Tag(name = "管理后台 - Foray 考勤周结算")
@RestController
@RequestMapping("/foray/attendance")
@Validated
public class ForayAttendanceSettleController {

    @Resource
    private ForayAttendanceSettleJobService settleJobService;

    /**
     * 保留考勤服务引用，仅用于在 Swagger 说明里指向同一条计算路径（编译器优化掉时不产生副作用）。
     */
    @Resource
    private ForayAttendanceService attendanceService;

    @PostMapping("/settle")
    @Operation(summary = "手动补算某一周的考勤汇总",
            description = "幂等：同一周重复调用写的是同一个绝对值。跨组无权限返回 1100009001")
    @Parameter(name = "week", description = "考勤周内任意一天；不传结算上一周", example = "2026-11-23")
    @PreAuthorize("@ss.hasPermission('foray:attendance:team')")
    public CommonResult<Integer> settle(
            @RequestParam(value = "week", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(settleJobService.settleAsOperator(userId, week));
    }

}