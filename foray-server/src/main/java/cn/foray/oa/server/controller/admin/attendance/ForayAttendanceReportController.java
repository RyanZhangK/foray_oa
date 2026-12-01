package cn.foray.oa.server.controller.admin.attendance;

import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceHeatmapRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceRankRespVO;
import cn.foray.oa.server.service.attendance.ForayAttendanceReportService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 考勤报表（热力图 / 排行榜）。
 *
 * <p>与 {@code ForayAttendanceController}（签到、周视图、请假、值日）分开挂：
 * 那个是「记录型」接口，按打卡动作鉴权（{@code foray:attendance:punch}）；
 * 这个只读统计，权限档位也另算，混在一个类里会让注解一眼看不出谁能调。
 */
@Tag(name = "管理后台 - Foray 考勤报表")
@RestController
@RequestMapping("/foray/attendance")
@Validated
public class ForayAttendanceReportController {

    @Resource
    private ForayAttendanceReportService attendanceReportService;

    @GetMapping("/heatmap")
    @Operation(summary = "考勤热力图", description = "默认查本人；查他人需 foray:attendance:team 且对方在可见组内。区间上限 366 天")
    @Parameter(name = "from", description = "开始日期（含），ISO 日期；省略=区间结束所在月 1 日", example = "2026-09-01")
    @Parameter(name = "to", description = "结束日期（含），ISO 日期；省略=今天", example = "2026-11-30")
    @Parameter(name = "userId", description = "目标用户；省略=本人", example = "285")
    @PreAuthorize("@ss.hasPermission('foray:attendance:query')")
    public CommonResult<ForayAttendanceHeatmapRespVO> getHeatmap(
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "userId", required = false) Long userId) {
        return success(attendanceReportService.getHeatmap(
                SecurityFrameworkUtils.getLoginUserId(), from, to, userId));
    }

    @GetMapping("/rank")
    @Operation(summary = "考勤排行榜", description = "默认区间=本月 1 日至今；deptId 省略时统计调用者可见组内全部成员")
    @Parameter(name = "from", description = "开始日期（含），ISO 日期；省略=本月 1 日", example = "2026-12-01")
    @Parameter(name = "to", description = "结束日期（含），ISO 日期；省略=今天", example = "2026-12-31")
    @Parameter(name = "deptId", description = "组部门编号；省略=全部可见组", example = "155")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rank')")
    public CommonResult<ForayAttendanceRankRespVO> getRank(
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "deptId", required = false) Long deptId) {
        return success(attendanceReportService.getRank(
                SecurityFrameworkUtils.getLoginUserId(), from, to, deptId));
    }

}