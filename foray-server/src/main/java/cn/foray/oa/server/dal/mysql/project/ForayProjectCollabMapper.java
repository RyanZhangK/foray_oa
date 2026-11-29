package cn.foray.oa.server.dal.mysql.project;

import cn.foray.oa.server.dal.dataobject.project.ForayProjectCollabDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 项目协作组 Mapper。
 */
@Mapper
public interface ForayProjectCollabMapper extends BaseMapperX<ForayProjectCollabDO> {

    default List<ForayProjectCollabDO> selectListByProjectId(Long projectId) {
        return selectList(ForayProjectCollabDO::getProjectId, projectId);
    }

    default List<ForayProjectCollabDO> selectListByProjectIds(Collection<Long> projectIds) {
        return selectList(ForayProjectCollabDO::getProjectId, projectIds);
    }

    /**
     * 物理清理某个项目的协作组关联。
     *
     * <p>用物理删而不是逻辑删：关联表的 {@code (project_id, dept_id, deleted)} 唯一键
     * 会让「逻辑删后再加回来」撞唯一键，而关联本身没有审计价值（项目主表的逻辑删已留痕）。
     */
    default int deleteByProjectId(Long projectId) {
        return delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayProjectCollabDO>()
                .eq(ForayProjectCollabDO::getProjectId, projectId));
    }

}
