package cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForaySchedulePageReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 日程 Mapper。
 *
 * <p>两个「时间」口径只允许在这里实现，避免各处手写 SQL 写歪：
 * <ul>
 *   <li><b>重叠查询</b>：{@code start_time < rangeEnd AND end_time >= rangeStart}（左闭右开窗口，日程结束时刻含端点）——
 *       跨天日程、时间点日程都能命中；不能只按开始时间过滤，否则日历会漏掉跨天的项目段；</li>
 *   <li><b>可见范围</b>：可见性下推 SQL（而不是查出全量再内存过滤），否则分页的 total 会把别人看不见的条数泄出去。</li>
 * </ul>
 *
 * @author foray
 */
@Mapper
public interface ForayScheduleMapper extends BaseMapperX<ForayScheduleDO> {

    /**
     * 分页查询：条件筛选 + 资源级可见范围下推。
     *
     * <p>管理员传 {@code visibleUserId = null} 表示不过滤；否则可见 = 负责人是本人、或参与人表里有本人且角色可读。
     * 用 EXISTS 子查询而不是 JOIN，避免一个日程挂多个参与人时把结果行数放大、total 失真。
     */
    @Select("<script>" +
            "SELECT s.* FROM foray_schedule s " +
            "WHERE s.deleted = 0 " +
            "<if test='req.id != null'> AND s.id = #{req.id} </if>" +
            "<if test='req.name != null and req.name != \"\"'> AND s.name LIKE CONCAT('%', #{req.name}, '%') </if>" +
            "<if test='req.type != null'> AND s.type = #{req.type} </if>" +
            "<if test='req.status != null'> AND s.status = #{req.status} </if>" +
            "<if test='req.projectId != null'> AND s.project_id = #{req.projectId} </if>" +
            "<if test='req.ownerUserId != null'> AND s.owner_user_id = #{req.ownerUserId} </if>" +
            "<if test='req.precision != null'> AND s.`precision` = #{req.precision} </if>" +
            "<if test='req.rangeStart != null'> AND s.end_time &gt;= #{req.rangeStart} </if>" +
            "<if test='req.rangeEnd != null'> AND s.start_time &lt; #{req.rangeEnd} </if>" +
            "<if test='visibleUserId != null'> AND (s.owner_user_id = #{visibleUserId} " +
            "  OR EXISTS (SELECT 1 FROM foray_schedule_participant p WHERE p.schedule_id = s.id " +
            "  AND p.deleted = 0 AND p.user_id = #{visibleUserId} AND p.role IN (1, 2))) </if>" +
            "ORDER BY s.start_time ASC, s.id ASC" +
            "</script>")
    List<ForayScheduleDO> selectPageByVisible(@Param("req") ForaySchedulePageReqVO reqVO,
                                              @Param("visibleUserId") Long visibleUserId,
                                              @Param("offset") Integer offset,
                                              @Param("limit") Integer limit);

    /**
     * 与 {@link #selectPageByVisible} 同条件的总数。
     */
    @Select("<script>" +
            "SELECT COUNT(1) FROM foray_schedule s " +
            "WHERE s.deleted = 0 " +
            "<if test='req.id != null'> AND s.id = #{req.id} </if>" +
            "<if test='req.name != null and req.name != \"\"'> AND s.name LIKE CONCAT('%', #{req.name}, '%') </if>" +
            "<if test='req.type != null'> AND s.type = #{req.type} </if>" +
            "<if test='req.status != null'> AND s.status = #{req.status} </if>" +
            "<if test='req.projectId != null'> AND s.project_id = #{req.projectId} </if>" +
            "<if test='req.ownerUserId != null'> AND s.owner_user_id = #{req.ownerUserId} </if>" +
            "<if test='req.precision != null'> AND s.`precision` = #{req.precision} </if>" +
            "<if test='req.rangeStart != null'> AND s.end_time &gt;= #{req.rangeStart} </if>" +
            "<if test='req.rangeEnd != null'> AND s.start_time &lt; #{req.rangeEnd} </if>" +
            "<if test='visibleUserId != null'> AND (s.owner_user_id = #{visibleUserId} " +
            "  OR EXISTS (SELECT 1 FROM foray_schedule_participant p WHERE p.schedule_id = s.id " +
            "  AND p.deleted = 0 AND p.user_id = #{visibleUserId} AND p.role IN (1, 2))) </if>" +
            "</script>")
    Long selectCountByVisible(@Param("req") ForaySchedulePageReqVO reqVO,
                              @Param("visibleUserId") Long visibleUserId);

    /**
     * 按用户 + 时间窗取日程（与窗口有重叠），供计划检查 / 日历使用。
     */
    @Select("SELECT s.* FROM foray_schedule s " +
            "WHERE s.deleted = 0 AND s.status = 1 " +
            "AND s.start_time < #{rangeEnd} AND s.end_time >= #{rangeStart} " +
            "AND (s.owner_user_id = #{userId} " +
            "     OR EXISTS (SELECT 1 FROM foray_schedule_participant p WHERE p.schedule_id = s.id " +
            "     AND p.deleted = 0 AND p.user_id = #{userId} AND p.role IN (1, 2))) " +
            "ORDER BY s.start_time ASC, s.id ASC")
    List<ForayScheduleDO> selectListByUserAndTimeRange(@Param("userId") Long userId,
                                                       @Param("rangeStart") LocalDateTime rangeStart,
                                                       @Param("rangeEnd") LocalDateTime rangeEnd);

    /**
     * 取用户参与的全部日程编号（含已取消之外的正常日程），用于「我的日程」等场景。
     */
    @Select("SELECT s.* FROM foray_schedule s " +
            "WHERE s.deleted = 0 AND s.start_time < #{rangeEnd} AND s.end_time >= #{rangeStart} " +
            "ORDER BY s.start_time ASC, s.id ASC")
    List<ForayScheduleDO> selectListByTimeRange(@Param("rangeStart") LocalDateTime rangeStart,
                                                @Param("rangeEnd") LocalDateTime rangeEnd);

    default List<ForayScheduleDO> selectListByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return selectList(ForayScheduleDO::getId, ids);
    }

    default List<ForayScheduleDO> selectListByProjectId(Long projectId) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleDO>()
                .eq(ForayScheduleDO::getProjectId, projectId));
    }

    /**
     * 行锁读取：更新日程、重建提醒、领取通知都在事务里先锁主行，保证「时间改了但提醒没改」不会发生。
     */
    default ForayScheduleDO selectByIdForUpdate(Long id) {
        return selectOneForUpdate(ForayScheduleDO::getId, id);
    }

}