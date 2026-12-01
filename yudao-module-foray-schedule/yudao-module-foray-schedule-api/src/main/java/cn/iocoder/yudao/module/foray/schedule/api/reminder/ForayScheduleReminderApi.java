package cn.iocoder.yudao.module.foray.schedule.api.reminder;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.schedule.api.reminder.dto.ForayScheduleReminderRespDTO;
import cn.iocoder.yudao.module.foray.schedule.enums.ApiConstants;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * 日程提醒只读 RPC 服务。
 *
 * @author foray
 */
@FeignClient(name = ApiConstants.NAME)
@Tag(name = "RPC 服务 - 日程提醒")
public interface ForayScheduleReminderApi {

    String PREFIX = ApiConstants.PREFIX + "/reminder/rpc";

    @GetMapping(PREFIX + "/get")
    @Operation(summary = "按编号获得提醒")
    @Parameter(name = "id", description = "提醒编号", required = true, example = "1024")
    CommonResult<ForayScheduleReminderRespDTO> getReminder(@RequestParam("id") Long id);

    @GetMapping(PREFIX + "/list-by-schedule")
    @Operation(summary = "获得日程下的全部提醒（含已取消）")
    @Parameter(name = "scheduleId", description = "日程编号", required = true, example = "1024")
    CommonResult<List<ForayScheduleReminderRespDTO>> getReminderListByScheduleId(
            @RequestParam("scheduleId") Long scheduleId);

}