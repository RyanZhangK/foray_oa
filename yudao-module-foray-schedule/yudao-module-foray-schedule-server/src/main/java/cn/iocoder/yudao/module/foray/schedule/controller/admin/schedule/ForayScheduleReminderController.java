package cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleReminderCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleReminderRespVO;
import cn.iocoder.yudao.module.foray.schedule.service.reminder.ForayScheduleReminderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 —— 日程提醒（外挂子资源）。
 *
 * <p>提醒<b>不是</b>日程字段：主表没有 notify 列，提醒有自己的编号、状态机与重试记录。
 * 所以这里是一个独立的子资源路径，而不是 {@code /foray/schedule/update} 里塞一个开关——
 * 改期与改提醒是两个独立意图，耦合在一起就会出现「只改名字却把提醒重置了」的问题。
 *
 * @author foray
 */
@Tag(name = "管理后台 - 日程提醒")
@RestController
@RequestMapping("/foray/schedule/reminder")
@Validated
public class ForayScheduleReminderController {

    @Resource
    private ForayScheduleReminderService reminderService;

    @PostMapping("/create")
    @Operation(summary = "为日程新增提醒", description = "触发时刻 = 截止边界 - 提前分钟数；同日程同提前量不可重复")
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Long> createReminder(
            @Valid @RequestBody ForayScheduleReminderCreateReqVO createReqVO) {
        return success(reminderService.createReminder(createReqVO));
    }

    @DeleteMapping("/delete")
    @Operation(summary = "取消提醒", description = "只改状态为已取消，保留审计记录；文档编号双主键校验，防越权删他人提醒")
    @Parameter(name = "scheduleId", description = "日程编号", required = true)
    @Parameter(name = "id", description = "提醒编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:update')")
    public CommonResult<Boolean> deleteReminder(@RequestParam("scheduleId") Long scheduleId,
                                                @RequestParam("id") Long id) {
        reminderService.deleteReminder(scheduleId, id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得提醒详情")
    @Parameter(name = "id", description = "提醒编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<ForayScheduleReminderRespVO> getReminder(@RequestParam("id") Long id) {
        return success(BeanUtils.toBean(reminderService.getReminder(id), ForayScheduleReminderRespVO.class));
    }

    @GetMapping("/list")
    @Operation(summary = "获得日程的提醒列表")
    @Parameter(name = "scheduleId", description = "日程编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:schedule:query')")
    public CommonResult<List<ForayScheduleReminderRespVO>> getReminderList(@RequestParam("scheduleId") Long scheduleId) {
        return success(BeanUtils.toBean(reminderService.getReminderListByScheduleId(scheduleId),
                ForayScheduleReminderRespVO.class));
    }

}