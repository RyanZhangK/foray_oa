package cn.foray.oa.server.dal.mysql.task;

import cn.foray.oa.server.controller.admin.core.vo.ForayTaskPageReqVO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Foray 事项 Mapper。
 *
 * <p>除常规 CRUD 外，这里提供两个「跨表口径聚合」，它们必须走 SQL 而不是在 Java 里拼：
 * <ul>
 *   <li>{@link #selectTaskIdsByProjectId}：按**多项目关联**取项目的全部事项
 *       （主项目 ∪ {@code foray_task_extra_project}），这是完成率分母的唯一正确来源；</li>
 *   <li>{@link #selectAcceptStats}：直接按 {@code accept_result} 聚合「有效数 / 完成数」，
 *       把「取消的出分母」这件事压在 SQL 里，避免 Java 侧漏判。</li>
 * </ul>
 * 两处都显式带 {@code deleted = 0}：{@code @Select} 原生 SQL 不享受
 * MyBatis-Plus 的逻辑删除自动注入，漏写就会把已删数据算进统计。
 */
@Mapper
public interface ForayTaskMapper extends BaseMapperX<ForayTaskDO> {

    default PageResult<ForayTaskDO> selectPage(ForayTaskPageReqVO reqVO) {
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayTaskDO> wrapper =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
        wrapper.like(reqVO.getName() != null && !reqVO.getName().isEmpty(),
                        ForayTaskDO::getName, reqVO.getName())
                .eq(reqVO.getProjectId() != null, ForayTaskDO::getProjectId, reqVO.getProjectId())
                .eq(reqVO.getOwnerDeptId() != null, ForayTaskDO::getOwnerDeptId, reqVO.getOwnerDeptId())
                .eq(reqVO.getPriority() != null && !reqVO.getPriority().isEmpty(),
                        ForayTaskDO::getPriority, reqVO.getPriority())
                .eq(reqVO.getExecStatus() != null, ForayTaskDO::getExecStatus, reqVO.getExecStatus())
                .eq(reqVO.getAcceptResult() != null, ForayTaskDO::getAcceptResult, reqVO.getAcceptResult());
        // 组员视角：主责组可见 ∪ 本组参与协作可见。
        // 两个条件必须包在同一个 and(...) 里再与外层筛选并联，否则会退化成「组内可见 or 任意筛选命中」。
        List<Long> ownerDeptIds = reqVO.getOwnerDeptIds();
        if (ownerDeptIds != null) {
            List<Long> collabTaskIds = reqVO.getCollabTaskIds();
            wrapper.and(inner -> {
                if (ownerDeptIds.isEmpty()) {
                    // 空部门集合配 collabTaskIds == null 表示「什么都看不见」，不能退化成查全部
                    inner.apply("1 = 0");
                    return;
                }
                inner.in(ForayTaskDO::getOwnerDeptId, ownerDeptIds);
                if (collabTaskIds != null && !collabTaskIds.isEmpty()) {
                    inner.or().in(ForayTaskDO::getId, collabTaskIds);
                }
            });
        }
        wrapper.orderByDesc(ForayTaskDO::getId);
        return selectPage(reqVO, wrapper);
    }

    /**
     * 取某个项目下的全部事项编号：主项目 ∪ 多项目关联。
     *
     * <p>这是「1/2 完成不能算成 1/1」的落点（审计 P2-7）。
     */
    @Select("""
            SELECT id FROM foray_task
             WHERE deleted = 0 AND project_id = #{projectId}
            UNION
            SELECT task_id FROM foray_task_extra_project
             WHERE deleted = 0 AND project_id = #{projectId}
            """)
    List<Long> selectTaskIdsByProjectId(@Param("projectId") Long projectId);

    /**
     * 聚合某个项目下的事项统计。
     *
     * <p>返回三列：{@code total}（有效事项数，已排除验收取消）、
     * {@code done}（验收通过数）、{@code cancelled}（验收取消数，便于页面解释分母）。
     * 零分母时 {@code total = 0}，由服务层写成「暂无事项」。
     */
    @Select("""
            SELECT COUNT(CASE WHEN accept_result IS NULL OR accept_result <> 3 THEN 1 END) AS total,
                   COUNT(CASE WHEN accept_result = 1 THEN 1 END)                          AS done,
                   COUNT(CASE WHEN accept_result = 3 THEN 1 END)                          AS cancelled
              FROM foray_task
             WHERE deleted = 0
               AND (project_id = #{projectId}
                    OR id IN (SELECT task_id FROM foray_task_extra_project
                               WHERE deleted = 0 AND project_id = #{projectId}))
            """)
    Map<String, Object> selectAcceptStats(@Param("projectId") Long projectId);

    default List<ForayTaskDO> selectListByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return selectBatchIds(ids);
    }

    default List<ForayTaskDO> selectListByIdsForUpdate(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return selectBatchIds(ids);
    }

}
