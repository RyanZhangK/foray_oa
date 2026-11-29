package cn.foray.oa.server.controller.admin.core;

import cn.foray.oa.server.controller.admin.core.vo.ForaySchedulePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleSaveReqVO;
import cn.foray.oa.server.service.schedule.ForayScheduleService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 日程。
 */
@Tag(name = "管理后台 - Foray 日程")
@RestController
@RequestMapping("/foray/schedule")
@Validated
public class ForayScheduleController {

    @Resource
    private ForayScheduleService scheduleService;

    @PostMapping("/create")
    @Operation(summary = "创建日程")
    @PreAuthorize("@ss.hasPermission('foray:schedule:create')")
    public CommonResult<Long> createSchedule(@Valid @RequestBody ForayScheduleSaveReqVO reqVO) {
        return success(scheduleService.createSchedule(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PutMapping("/update")
    @Operation(summary = "更新日程")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> updateSchedule(@Valid @RequestBody ForayScheduleSaveReqVO reqVO) {
        scheduleService.updateSchedule(reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除日程")
    @Parameter(name = "id", description = "日程编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:delete')")
    public CommonResult<Boolean> deleteSchedule(@RequestParam("id") Long id) {
        scheduleService.deleteSchedule(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得日程详情")
    @Parameter(name = "id", description = "日程编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<ForayScheduleRespVO> getSchedule(@RequestParam("id") Long id) {
        return success(scheduleService.getSchedule(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得日程分页")
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<PageResult<ForayScheduleRespVO>> getSchedulePage(@Valid ForaySchedulePageReqVO reqVO) {
        return success(scheduleService.getSchedulePage(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/overlapping")
    @Operation(summary = "获得与时间窗重叠的日程（日历 / 甘特）")
    @Parameter(name = "from", description = "窗口起点")
    @Parameter(name = "to", description = "窗口终点")
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<List<ForayScheduleRespVO>> getScheduleListOverlapping(
            @RequestParam("from") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam("to") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return success(scheduleService.getScheduleListOverlapping(from, to,
                SecurityFrameworkUtils.getLoginUserId()));
    }

}
