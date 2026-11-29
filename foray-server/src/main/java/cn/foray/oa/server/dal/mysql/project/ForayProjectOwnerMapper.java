package cn.foray.oa.server.dal.mysql.project;

import cn.foray.oa.server.dal.dataobject.project.ForayProjectOwnerDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 项目负责人 Mapper。
 */
@Mapper
public interface ForayProjectOwnerMapper extends BaseMapperX<ForayProjectOwnerDO> {

    default List<ForayProjectOwnerDO> selectListByProjectId(Long projectId) {
        return selectList(ForayProjectOwnerDO::getProjectId, projectId);
    }

    default List<ForayProjectOwnerDO> selectListByProjectIds(Collection<Long> projectIds) {
        return selectList(ForayProjectOwnerDO::getProjectId, projectIds);
    }

    default int deleteByProjectId(Long projectId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayProjectOwnerDO>()
                .eq(ForayProjectOwnerDO::getProjectId, projectId));
    }

}
