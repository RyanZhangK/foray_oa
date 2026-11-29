package cn.foray.oa.server.dal.mysql.task;

import cn.foray.oa.server.dal.dataobject.task.ForayTaskAcceptLogDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * Foray 事项验收日志 Mapper。
 */
@Mapper
public interface ForayTaskAcceptLogMapper extends BaseMapperX<ForayTaskAcceptLogDO> {

    /**
     * 按时间正序取某个事项的验收历史（页面按时间线展示）。
     */
    default List<ForayTaskAcceptLogDO> selectListByTaskId(Long taskId) {
        return selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskAcceptLogDO>()
                .eq(ForayTaskAcceptLogDO::getTaskId, taskId)
                .orderByAsc(ForayTaskAcceptLogDO::getId));
    }

}
