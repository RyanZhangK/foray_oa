package cn.iocoder.yudao.module.foray.attendance.controller.admin.punch;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCorrectReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.service.punch.ForayAttendancePunchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 考勤打卡。路径统一 {@code /foray/attendance/punch}，权限点统一 {@code foray:attendance:punch:*}。
 */
@Tag(name = "管理后台 - 考勤打卡")
@RestController
@RequestMapping("/foray/attendance/punch")
@Validated
public class ForayAttendancePunchController {

    @Resource
    private ForayAttendancePunchService punchService;

    @PostMapping
    @Operation(summary = "打卡", description = "签到 / 签退。同一 clientRequestId 重放只返回同一条记录；用户编号只取登录态")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:create')")
    public CommonResult<Long> createPunch(@Valid @RequestBody ForayAttendancePunchCreateReqVO reqVO) {
        return success(punchService.createPunch(reqVO));
    }

    @GetMapping("/my-page")
    @Operation(summary = "获得我的打卡分页")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:query')")
    public CommonResult<PageResult<ForayAttendancePunchRespVO>> getMyPunchPage(
            @Valid ForayAttendancePunchPageReqVO reqVO) {
        PageResult<ForayAttendancePunchDO> page =
                punchService.getMyPunchPage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertPunchList(page.getList()), page.getTotal()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得打卡分页（管理端）")
    // M1：管理端能看全租户的打卡明细（等于全员的出勤轨迹），必须是更宽的 manage 权限；*:query 只用于本人 /my-page
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:manage')")
    public CommonResult<PageResult<ForayAttendancePunchRespVO>> getPunchPage(
            @Valid ForayAttendancePunchPageReqVO reqVO) {
        PageResult<ForayAttendancePunchDO> page =
                punchService.getPunchPage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertPunchList(page.getList()), page.getTotal()));
    }

    @PostMapping("/{id}/correction")
    @Operation(summary = "更正打卡", description = "追加一条更正记录并作废原记录；不原地修改历史")
    @Parameter(name = "id", description = "被更正的打卡编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:correct')")
    public CommonResult<Long> correctPunch(@PathVariable("id") Long id,
                                           @Valid @RequestBody ForayAttendancePunchCorrectReqVO reqVO) {
        return success(punchService.correctPunch(id, reqVO));
    }

}
