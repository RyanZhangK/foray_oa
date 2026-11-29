package cn.foray.oa.server.dal.mysql.project;

import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 项目 Mapper。
 *
 * <p>{@link BaseMapperX} 已带逻辑删除条件（{@code deleted = 0}），这里不再重复写。
 */
@Mapper
public interface ForayProjectMapper extends BaseMapperX<ForayProjectDO> {

    /**
     * 分页查询项目。支持按状态与主责组过滤，按创建时间倒序（新项目在前）。
     */
    default PageResult<ForayProjectDO> selectPage(cn.foray.oa.server.controller.admin.core.vo.ForayProjectPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayProjectDO>()
                .likeIfPresent(ForayProjectDO::getName, reqVO.getName())
                .eqIfPresent(ForayProjectDO::getStatus, reqVO.getStatus())
                .eqIfPresent(ForayProjectDO::getOwnerDeptId, reqVO.getOwnerDeptId())
                .inIfPresent(ForayProjectDO::getOwnerDeptId, reqVO.getOwnerDeptIds())
                .orderByDesc(ForayProjectDO::getId));
    }

    /**
     * 按数据权限分页：可见项目 = 主责在我的可见部门 ∪ 我方组参与协作的项目。
     *
     * <p>为什么要这个专用方法而不是在 <code>selectPage</code> 里堆条件：
     * 协作可见性需要 <code>owner_dept_id IN (...) OR id IN (协作项目集合)</code> 这种**括号分组**的
     * OR 条件，用 LambdaQueryWrapperX 的链式 ifPresent 拼会与其它过滤条件错误地并联
     * （变成「名字匹配 OR 协作」），等于绕过前端筛选。这里显式用 <code>and(...)</code> 包一层。
     *
     * <p><code>collabProjectIds</code> 为空表示「只有主责可见」；
     * <code>ownerDeptIds</code> 为 null 表示全量可见（站长 / 维护员），此时只保留前端显式过滤条件。
     */
    default PageResult<ForayProjectDO> selectPageForScope(
            cn.foray.oa.server.controller.admin.core.vo.ForayProjectPageReqVO reqVO) {
        List<Long> ownerDeptIds = reqVO.getOwnerDeptIds();
        List<Long> collabProjectIds = reqVO.getCollabProjectIds();
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayProjectDO> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        wrapper.like(reqVO.getName() != null && !reqVO.getName().isEmpty(),
                        ForayProjectDO::getName, reqVO.getName())
                .eq(reqVO.getStatus() != null && !reqVO.getStatus().isEmpty(),
                        ForayProjectDO::getStatus, reqVO.getStatus())
                .eq(reqVO.getOwnerDeptId() != null, ForayProjectDO::getOwnerDeptId, reqVO.getOwnerDeptId());
        if (ownerDeptIds != null) {
            wrapper.and(inner -> {
                inner.in(ForayProjectDO::getOwnerDeptId, ownerDeptIds);
                if (collabProjectIds != null && !collabProjectIds.isEmpty()) {
                    inner.or().in(ForayProjectDO::getId, collabProjectIds);
                }
            });
        }
        wrapper.orderByDesc(ForayProjectDO::getId);
        return selectPage(reqVO, wrapper);
    }

}
