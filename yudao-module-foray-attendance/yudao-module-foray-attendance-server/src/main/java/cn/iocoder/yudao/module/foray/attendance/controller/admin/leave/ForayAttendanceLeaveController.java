package cn.iocoder.yudao.module.foray.attendance.controller.admin.leave;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeavePageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.service.leave.ForayAttendanceLeaveService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 请假登记。
 *
 * <p>「请假」不是审批流：本模块只管「这一天这个人不在岗且不该算异常」这个事实，
 * 审批在 OA 模块走完流程后把结果落到这里。所以这里的写接口只接受日期区间，不接受审批意见之类的字段。
 */
@Tag(name = "管理后台 - 考勤请假")
@RestController
@RequestMapping("/foray/attendance/leave")
@Validated
public class ForayAttendanceLeaveController {

    @Resource
    private ForayAttendanceLeaveService leaveService;

    @PostMapping
    @Operation(summary = "登记请假", description = "按日期区间登记，一天一行；返回实际新增的天数")
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave:create')")
    public CommonResult<Integer> createLeave(@Valid @RequestBody ForayAttendanceLeaveCreateReqVO reqVO) {
        return success(leaveService.createLeave(reqVO));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除请假")
    @Parameter(name = "id", description = "请假编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave:delete')")
    public CommonResult<Boolean> deleteLeave(@PathVariable("id") Long id) {
        leaveService.deleteLeave(id);
        return success(true);
    }

    @GetMapping("/my-page")
    @Operation(summary = "获得我的请假分页")
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave:query')")
    public CommonResult<PageResult<ForayAttendanceLeaveRespVO>> getMyLeavePage(
            @Valid ForayAttendanceLeavePageReqVO reqVO) {
        PageResult<ForayAttendanceLeaveDO> page = leaveService.getMyLeavePage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertLeaveList(page.getList()), page.getTotal()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得请假分页（管理端）")
    // M1：管理端能看全租户的请假，必须是更宽的 manage 权限；*:query 只用于本人 /my-page
    @PreAuthorize("@ss.hasPermission('foray:attendance:leave:manage')")
    public CommonResult<PageResult<ForayAttendanceLeaveRespVO>> getLeavePage(
            @Valid ForayAttendanceLeavePageReqVO reqVO) {
        PageResult<ForayAttendanceLeaveDO> page = leaveService.getLeavePage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertLeaveList(page.getList()), page.getTotal()));
    }

}
