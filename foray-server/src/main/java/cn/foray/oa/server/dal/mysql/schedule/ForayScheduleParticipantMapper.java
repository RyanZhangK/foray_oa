package cn.foray.oa.server.dal.mysql.schedule;

import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleParticipantDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 日程参与人 Mapper。
 */
@Mapper
public interface ForayScheduleParticipantMapper extends BaseMapperX<ForayScheduleParticipantDO> {

    default List<ForayScheduleParticipantDO> selectListByScheduleId(Long scheduleId) {
        return selectList(ForayScheduleParticipantDO::getScheduleId, scheduleId);
    }

    default List<ForayScheduleParticipantDO> selectListByScheduleIds(Collection<Long> scheduleIds) {
        return selectList(ForayScheduleParticipantDO::getScheduleId, scheduleIds);
    }

    default int deleteByScheduleId(Long scheduleId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getScheduleId, scheduleId));
    }

}
