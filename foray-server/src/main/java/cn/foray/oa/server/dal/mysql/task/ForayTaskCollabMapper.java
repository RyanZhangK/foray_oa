package cn.foray.oa.server.dal.mysql.task;

import cn.foray.oa.server.dal.dataobject.task.ForayTaskCollabDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 事项协作组 Mapper。
 */
@Mapper
public interface ForayTaskCollabMapper extends BaseMapperX<ForayTaskCollabDO> {

    default List<ForayTaskCollabDO> selectListByTaskId(Long taskId) {
        return selectList(ForayTaskCollabDO::getTaskId, taskId);
    }

    default List<ForayTaskCollabDO> selectListByTaskIds(Collection<Long> taskIds) {
        return selectList(ForayTaskCollabDO::getTaskId, taskIds);
    }

    /**
     * 物理清理：关联表的唯一键含 {@code deleted}，逻辑删后再加回会撞键。
     */
    default int deleteByTaskId(Long taskId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskCollabDO>()
                .eq(ForayTaskCollabDO::getTaskId, taskId));
    }

}
