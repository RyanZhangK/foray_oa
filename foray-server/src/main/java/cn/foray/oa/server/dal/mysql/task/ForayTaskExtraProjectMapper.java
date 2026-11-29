package cn.foray.oa.server.dal.mysql.task;

import cn.foray.oa.server.dal.dataobject.task.ForayTaskExtraProjectDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 事项多项目关联 Mapper。
 */
@Mapper
public interface ForayTaskExtraProjectMapper extends BaseMapperX<ForayTaskExtraProjectDO> {

    default List<ForayTaskExtraProjectDO> selectListByTaskId(Long taskId) {
        return selectList(ForayTaskExtraProjectDO::getTaskId, taskId);
    }

    default List<ForayTaskExtraProjectDO> selectListByTaskIds(Collection<Long> taskIds) {
        return selectList(ForayTaskExtraProjectDO::getTaskId, taskIds);
    }

    default int deleteByTaskId(Long taskId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskExtraProjectDO>()
                .eq(ForayTaskExtraProjectDO::getTaskId, taskId));
    }

}
