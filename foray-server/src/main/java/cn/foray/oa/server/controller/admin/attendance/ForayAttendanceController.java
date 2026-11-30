package cn.foray.oa.server.controller.admin.attendance;

import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveSaveReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendancePunchReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendancePunchRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceWeekRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayTeamWeekRespVO;
import cn.foray.oa.server.service.attendance.ForayAttendanceService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 考勤（打卡、周视图、请假）。
 *
 * <p>权限码分成三档，刻意不合并：
 * <ul>
 *   <li>{@code foray:attendance:punch} —— 自己的签到签退；</li>
 *   <li>{@code foray:attendance:query} —— 看自己的周视图与请假；</li>
 *   <li>{@code foray:attendance:team} —— 组长按组看（跨组仍由服务层 1100009001 兜住）。</li>
 * </ul>
 * 值日表另开 {@link ForayDutyController}，因为它的写权限面是「站长 / 维护员维护公共配置」，
 * 与人自己的打卡不是同一件事。
 */
@Tag(name = "管理后台 - Foray 考勤")
@RestController
@RequestMapping("/foray/attendance")
@Validated
public class ForayAttendanceController {

    @Resource
    private ForayAttendanceService attendanceService;

    @PostMapping("/check-in")
    @Operation(summary = "签到", description = "时刻取服务端当前时间（Asia/Shanghai）；已有未签退的会话时拒绝")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch')")
    public CommonResult<ForayAttendancePunchRespVO> checkIn(@RequestBody(required = false) ForayAttendancePunchReqVO reqVO) {
        String remark = reqVO == null ? null : reqVO.getRemark();
        return success(attendanceService.checkIn(SecurityFrameworkUtils.getLoginUserId(), remark));
    }

    @PostMapping("/check-out")
    @Operation(summary = "签退", description = "闭合最近一条未签退的会话；没有未闭合会话时拒绝")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch')")
    public CommonResult<ForayAttendancePunchRespVO> checkOut(
            @RequestBody(required = false) ForayAttendancePunchReqVO reqVO) {
        String remark = reqVO == null ? null : reqVO.getRemark();
        return success(attendanceService.checkOut(SecurityFrameworkUtils.getLoginUserId(), remark));
    }

    @GetMapping("/open")
    @Operation(summary = "查当前是否处于已签到未签退状态")
    @PreAuthorize("@ss.hasPermission('foray:attendance:query')")
    public CommonResult<ForayAttendancePunchRespVO> getOpen() {
        return success(attendanceService.getOpenPunch(SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/my-week")
    @Operation(summary = "本人某一周的考勤（不传 week 取本周）")
    @Parameter(name = "week", description = "考勤周内任意一天，服务端归一化到该周周一", example = "2026-11-30")
    @PreAuthorize("@ss.hasPermission('foray:attendance:query')")
    public CommonResult<ForayAttendanceWeekRespVO> getMyWeek(
            @RequestParam(value = "week", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week) {
        return success(attendanceService.getMyWeek(SecurityFrameworkUtils.getLoginUserId(), week));
    }

    @GetMapping("/team-week")
    @Operation(summary = "组长按组查看某一周的考勤", description = "跨组返回 1100009001")
    @Parameter(name = "deptId", description = "组部门编号；不传取本人所属组", example = "155")
    @Parameter(name = "week", description = "考勤周内任意一天", example = "2026-11-30")
    @Parameter(name = "includeEmpty", description = "是否列出本周无记录的人", example = "true")
    @PreAuthorize("@ss.hasPermission('foray:attendance:team')")
    public CommonResult<ForayTeamWeekRespVO> getTeamWeek(@RequestParam(value = "deptId", required = false) Long deptId,
                                                         @RequestParam(value = "week", required = false)
                                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
                                                         @RequestParam(value = "includeEmpty", required = false,
                                                                 defaultValue = "true") Boolean includeEmpty) {
        return success(attendanceService.getTeamWeek(SecurityFrameworkUtils.getLoginUserId(), deptId, week,
                Boolean.TRUE.equals(includeEmpty)));
    }

    @PostMapping("/leave/save")
    @Operation(summary = "录入请假（按天覆盖）")
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave')")
    public CommonResult<ForayAttendanceLeaveRespVO> saveLeave(@Valid @RequestBody ForayAttendanceLeaveSaveReqVO reqVO) {
        return success(attendanceService.saveLeave(SecurityFrameworkUtils.getLoginUserId(), reqVO));
    }

    @DeleteMapping("/leave/delete")
    @Operation(summary = "取消请假")
    @Parameter(name = "userId", description = "用户编号；不传表示本人", example = "285")
    @Parameter(name = "leaveDate", description = "请假日期", required = true, example = "2026-12-01")
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave')")
    public CommonResult<Boolean> deleteLeave(@RequestParam(value = "userId", required = false) Long userId,
                                             @RequestParam("leaveDate")
                                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate leaveDate) {
        attendanceService.deleteLeave(SecurityFrameworkUtils.getLoginUserId(), userId, leaveDate);
        return success(true);
    }

    @GetMapping("/leave/my-list")
    @Operation(summary = "本人某段日期的请假（左闭右开）")
    @Parameter(name = "beginDate", description = "起始日期（含）", required = true, example = "2026-11-30")
    @Parameter(name = "endDate", description = "结束日期（不含）", required = true, example = "2026-12-07")
    @PreAuthorize("@ss.hasPermission('foray:attendance:query')")
    public CommonResult<List<ForayAttendanceLeaveRespVO>> listMyLeave(
            @RequestParam("beginDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam("endDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return success(attendanceService.listMyLeave(SecurityFrameworkUtils.getLoginUserId(), beginDate, endDate));
    }

    @GetMapping("/leave/team-list")
    @Operation(summary = "组长按组查看请假", description = "跨组返回 1100009001")
    @Parameter(name = "deptId", description = "组部门编号；不传取本人所属组", example = "155")
    @PreAuthorize("@ss.hasPermission('foray:attendance:team')")
    public CommonResult<List<ForayAttendanceLeaveRespVO>> listTeamLeave(
            @RequestParam(value = "deptId", required = false) Long deptId,
            @RequestParam("beginDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam("endDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return success(attendanceService.listTeamLeave(SecurityFrameworkUtils.getLoginUserId(), deptId, beginDate,
                endDate));
    }

}