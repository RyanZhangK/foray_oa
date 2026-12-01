package cn.iocoder.yudao.module.foray.schedule.api.schedule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.schedule.api.schedule.dto.ForayScheduleRespDTO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForayScheduleService;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 日程 RPC 实现（供其它 foray 模块只读调用）。
 *
 * <p>这里<b>不做</b>用户级资源鉴权：调用方是服务内部（例如考勤周结算要排除日程占用），
 * 没有「当前登录用户」这个概念。因此 RPC 只暴露「按编号取」「按人取窗口内」两类最小能力，
 * 且一律过滤已取消与已删除的记录，绝不暴露写操作。
 *
 * @author foray
 */
@RestController
@Validated
public class ForayScheduleApiImpl implements ForayScheduleApi {

    @Resource
    private ForayScheduleService scheduleService;

    @Resource
    private ForayScheduleParticipantMapper participantMapper;

    @Override
    public CommonResult<ForayScheduleRespDTO> getSchedule(Long id) {
        List<ForayScheduleDO> list = scheduleService.getScheduleList(List.of(id));
        return success(list.isEmpty() ? null : buildRespDTO(list.get(0)));
    }

    @Override
    public CommonResult<List<ForayScheduleRespDTO>> getScheduleListByUserAndPeriod(Long userId,
                                                                                  LocalDateTime startTime,
                                                                                  LocalDateTime endTime) {
        // userId 为空时回落到「当前登录用户」在服务内部不可用，因此这里必须显式传人
        if (userId == null) {
            return success(List.of());
        }
        List<ForayScheduleDO> list = scheduleService.getScheduleListByUserAndTimeRange(userId, startTime, endTime);
        return success(buildRespDTOList(list));
    }

    @Override
    public CommonResult<List<ForayScheduleRespDTO>> getScheduleList(Collection<Long> ids) {
        return success(buildRespDTOList(scheduleService.getScheduleList(ids)));
    }

    private List<ForayScheduleRespDTO> buildRespDTOList(List<ForayScheduleDO> list) {
        return BeanUtils.toBean(list, ForayScheduleRespDTO.class, dto -> {
            // 参与人按条查询：RPC 的批量入参通常只有几条，够用且避免 N+1 的 join 复杂度
            List<Long> userIds = participantMapper.selectUserIdsByScheduleId(dto.getId());
            dto.setParticipantUserIds(userIds);
        });
    }

    private ForayScheduleRespDTO buildRespDTO(ForayScheduleDO schedule) {
        ForayScheduleRespDTO dto = BeanUtils.toBean(schedule, ForayScheduleRespDTO.class);
        dto.setParticipantUserIds(participantMapper.selectUserIdsByScheduleId(schedule.getId()));
        return dto;
    }

}