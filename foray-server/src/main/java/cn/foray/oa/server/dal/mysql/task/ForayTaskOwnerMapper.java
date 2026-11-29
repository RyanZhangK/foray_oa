package cn.foray.oa.server.dal.mysql.task;

import cn.foray.oa.server.dal.dataobject.task.ForayTaskOwnerDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 事项负责人 Mapper。
 */
@Mapper
public interface ForayTaskOwnerMapper extends BaseMapperX<ForayTaskOwnerDO> {

    default List<ForayTaskOwnerDO> selectListByTaskId(Long taskId) {
        return selectList(ForayTaskOwnerDO::getTaskId, taskId);
    }

    default List<ForayTaskOwnerDO> selectListByTaskIds(Collection<Long> taskIds) {
        return selectList(ForayTaskOwnerDO::getTaskId, taskIds);
    }

    default List<ForayTaskOwnerDO> selectListByUserId(Long userId) {
        return selectList(ForayTaskOwnerDO::getUserId, userId);
    }

    default int deleteByTaskId(Long taskId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskOwnerDO>()
                .eq(ForayTaskOwnerDO::getTaskId, taskId));
    }

}
