package cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapMemberRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapRespVO;
import cn.iocoder.yudao.module.foray.attendance.service.heatmap.ForayAttendanceHeatmapService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 考勤热力图、日详情与成员选择器（OA-30 / OA-31，只读）。
 *
 * <p>本人恒可；跨用户必须同时具备 week:query、专用只读权限 week:team:query 及按该权限过滤角色后的组织范围。
 * 未授权统一返回 FORBIDDEN（不泄漏目标是否存在）。</p>
 */
@Tag(name = "管理后台 - 考勤热力图与日详情")
@RestController
@RequestMapping("/foray/attendance")
@Validated
public class ForayAttendanceHeatmapController {

    @Resource
    private ForayAttendanceHeatmapService heatmapService;

    @GetMapping("/heatmap/my")
    @Operation(summary = "获得我的考勤热力图", description = "只读；不支持 userId 参数；不传日期时默认最近 365 天")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:query')")
    public CommonResult<ForayAttendanceHeatmapRespVO> getMyHeatmap(
            @Parameter(name = "startDate", description = "开始日期（含），与 endDate 同时传")
            @RequestParam(value = "startDate", required = false) LocalDate startDate,
            @Parameter(name = "endDate", description = "结束日期（含），与 startDate 同时传")
            @RequestParam(value = "endDate", required = false) LocalDate endDate) {
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        return success(heatmapService.getHeatmap(loginUserId, loginUserId, startDate, endDate));
    }

    @GetMapping("/heatmap/user")
    @Operation(summary = "获得指定成员的考勤热力图", description = "只读；需 week:query + week:team:query + 授权组织范围；不提供排名")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:query')")
    public CommonResult<ForayAttendanceHeatmapRespVO> getUserHeatmap(
            @Parameter(name = "userId", description = "目标成员编号", required = true)
            @RequestParam("userId") Long userId,
            @Parameter(name = "startDate", description = "开始日期（含），与 endDate 同时传")
            @RequestParam(value = "startDate", required = false) LocalDate startDate,
            @Parameter(name = "endDate", description = "结束日期（含），与 startDate 同时传")
            @RequestParam(value = "endDate", required = false) LocalDate endDate) {
        return success(heatmapService.getHeatmap(SecurityFrameworkUtils.getLoginUserId(), userId, startDate, endDate));
    }

    @GetMapping("/heatmap/members")
    @Operation(summary = "获得当前登录人可查看的成员列表", description = "仅授权对象；本人恒含；无跨用户权限只返回本人")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:query')")
    public CommonResult<List<ForayAttendanceHeatmapMemberRespVO>> getHeatmapMembers() {
        return success(heatmapService.getMembers(SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/day/detail")
    @Operation(summary = "获得某日考勤详情", description = "只读；datetime 任意合法日期均返回 200；跨用户需 week:query + week:team:query + 授权组织范围")
    @PreAuthorize("@ss.hasPermission('foray:attendance:week:query')")
    public CommonResult<ForayAttendanceHeatmapDayRespVO> getHeatmapDay(
            @Parameter(name = "date", description = "目标日期", required = true)
            @RequestParam("date") LocalDate date,
            @Parameter(name = "userId", description = "目标成员编号，不传默认本人")
            @RequestParam(value = "userId", required = false) Long userId) {
        return success(heatmapService.getHeatmapDay(SecurityFrameworkUtils.getLoginUserId(), userId, date));
    }

}
