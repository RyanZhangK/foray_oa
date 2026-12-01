package cn.iocoder.yudao.module.foray.schedule.api.reminder;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.schedule.api.reminder.dto.ForayScheduleReminderRespDTO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleReminderMapper;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 日程提醒 RPC 实现（只读）。
 *
 * <p>只暴露查询：提醒的建立与作废必须与日程改期在同一个事务里完成，
 * 跨模块开放写接口会让「日程时间改了、提醒没改」重新变成可能。
 *
 * @author foray
 */
@RestController
@Validated
public class ForayScheduleReminderApiImpl implements ForayScheduleReminderApi {

    @Resource
    private ForayScheduleReminderMapper reminderMapper;

    @Override
    public CommonResult<ForayScheduleReminderRespDTO> getReminder(Long id) {
        ForayScheduleReminderDO reminder = reminderMapper.selectById(id);
        return success(BeanUtils.toBean(reminder, ForayScheduleReminderRespDTO.class));
    }

    @Override
    public CommonResult<List<ForayScheduleReminderRespDTO>> getReminderListByScheduleId(Long scheduleId) {
        List<ForayScheduleReminderDO> list = reminderMapper.selectListByScheduleId(scheduleId);
        return success(BeanUtils.toBean(list, ForayScheduleReminderRespDTO.class));
    }

}