package cn.iocoder.yudao.module.foray.attendance.controller.admin.duty;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import cn.iocoder.yudao.module.foray.attendance.service.duty.ForayAttendanceDutyService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 值日安排。
 *
 * <p>查询某天谁值日走 {@code /list?dutyDate=}：当天有按日期的安排就用它，
 * <b>没有才回落</b>到同星期的长期规则——这个优先级是旧门户的既定行为，不能改。
 */
@Tag(name = "管理后台 - 考勤值日")
@RestController
@RequestMapping("/foray/attendance/duty")
@Validated
public class ForayAttendanceDutyController {

    @Resource
    private ForayAttendanceDutyService dutyService;

    @PostMapping
    @Operation(summary = "登记值日", description = "按日期或按星期二选一；返回实际新增的人数")
    @PreAuthorize("@ss.hasPermission('foray:attendance:duty:create')")
    public CommonResult<Integer> createDuty(@Valid @RequestBody ForayAttendanceDutyCreateReqVO reqVO) {
        return success(dutyService.createDuty(reqVO));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除值日")
    @Parameter(name = "id", description = "值日记录编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:attendance:duty:delete')")
    public CommonResult<Boolean> deleteDuty(@PathVariable("id") Long id) {
        dutyService.deleteDuty(id);
        return success(true);
    }

    @GetMapping("/list")
    @Operation(summary = "获得某天的值日人员", description = "按日期优先；当天没有日期行时回落到同星期的长期规则")
    @Parameter(name = "dutyDate", description = "日期，不传默认今天（北京时间）")
    @PreAuthorize("@ss.hasPermission('foray:attendance:duty:query')")
    public CommonResult<ForayAttendanceDutyDayRespVO> getDutyOfDay(
            @RequestParam(value = "dutyDate", required = false) LocalDate dutyDate) {
        return success(dutyService.getDutyOfDay(dutyDate));
    }

    @GetMapping("/page")
    @Operation(summary = "获得值日分页")
    @PreAuthorize("@ss.hasPermission('foray:attendance:duty:query')")
    public CommonResult<PageResult<ForayAttendanceDutyRespVO>> getDutyPage(@Valid ForayAttendanceDutyPageReqVO reqVO) {
        PageResult<ForayAttendanceDutyDO> page = dutyService.getDutyPage(reqVO);
        return success(new PageResult<>(ForayAttendanceConvert.convertDutyList(page.getList()), page.getTotal()));
    }

}
