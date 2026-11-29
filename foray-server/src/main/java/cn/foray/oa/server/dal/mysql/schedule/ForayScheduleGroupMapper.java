package cn.foray.oa.server.dal.mysql.schedule;

import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleGroupDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 日程相关组 Mapper。
 */
@Mapper
public interface ForayScheduleGroupMapper extends BaseMapperX<ForayScheduleGroupDO> {

    default List<ForayScheduleGroupDO> selectListByScheduleId(Long scheduleId) {
        return selectList(ForayScheduleGroupDO::getScheduleId, scheduleId);
    }

    default List<ForayScheduleGroupDO> selectListByScheduleIds(Collection<Long> scheduleIds) {
        return selectList(ForayScheduleGroupDO::getScheduleId, scheduleIds);
    }

    default int deleteByScheduleId(Long scheduleId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayScheduleGroupDO>()
                .eq(ForayScheduleGroupDO::getScheduleId, scheduleId));
    }

}
