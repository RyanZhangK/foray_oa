package cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleParticipantDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 日程参与人 Mapper。
 *
 * <p>权限判定全部走这里：{@link #selectRole} 只返回有效（未删除）的一条角色，
 * 服务层据此判断「能不能读 / 能不能写」，绝不在 Controller 里自己拼判断。
 *
 * @author foray
 */
@Mapper
public interface ForayScheduleParticipantMapper extends BaseMapperX<ForayScheduleParticipantDO> {

    default List<ForayScheduleParticipantDO> selectListByScheduleId(Long scheduleId) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getDeleted, false)
                .eq(ForayScheduleParticipantDO::getScheduleId, scheduleId)
                .orderByAsc(ForayScheduleParticipantDO::getRole)
                .orderByAsc(ForayScheduleParticipantDO::getId));
    }

    default List<ForayScheduleParticipantDO> selectListByScheduleIds(Collection<Long> scheduleIds) {
        if (scheduleIds == null || scheduleIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getDeleted, false)
                .in(ForayScheduleParticipantDO::getScheduleId, scheduleIds));
    }

    default List<ForayScheduleParticipantDO> selectListByUserId(Long userId) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getDeleted, false)
                .eq(ForayScheduleParticipantDO::getUserId, userId));
    }

    default ForayScheduleParticipantDO selectByScheduleIdAndUserId(Long scheduleId, Long userId) {
        // 用 selectFirstOne：历史数据里同一人可能既有「参与人」又有「关注者」两行，selectOne 会抛 TooManyResults
        return selectFirstOne(new LambdaQueryWrapperX<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getDeleted, false)
                .eq(ForayScheduleParticipantDO::getScheduleId, scheduleId)
                .eq(ForayScheduleParticipantDO::getUserId, userId)
                .orderByAsc(ForayScheduleParticipantDO::getRole));
    }

    /**
     * 取某用户在某日程上的角色，没有返回 {@code null}。
     */
    default Integer selectRole(Long scheduleId, Long userId) {
        ForayScheduleParticipantDO participant = selectByScheduleIdAndUserId(scheduleId, userId);
        return participant == null ? null : participant.getRole();
    }

    default ForayScheduleParticipantDO selectOwnerParticipant(Long scheduleId) {
        return selectFirstOne(new LambdaQueryWrapperX<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getDeleted, false)
                .eq(ForayScheduleParticipantDO::getScheduleId, scheduleId)
                .eq(ForayScheduleParticipantDO::getRole, ForayParticipantRoleEnum.OWNER.getRole()));
    }

    /**
     * 逻辑删除某日程下的全部参与人记录（重建参与人列表时用）。
     *
     * <p>必须走逻辑删除（{@code delete} 方法）而不是物理删除：参与人表带着
     * {@code uk_participant_schedule_user / uk_participant_primary_owner} 两条唯一键，
     * 逻辑删除会把 userKey 改成「编号_删除时间」，于是「删掉再加同一个人」不会撞键。
     */
    default int deleteByScheduleId(Long scheduleId) {
        return delete(new LambdaQueryWrapper<ForayScheduleParticipantDO>()
                .eq(ForayScheduleParticipantDO::getScheduleId, scheduleId));
    }

    /**
     * 一次拿到「用户可读的全部日程编号」，用于列表接口的可见性下推兜底（例如 RPC 与提醒收件人计算）。
     */
    @Select("SELECT DISTINCT p.schedule_id FROM foray_schedule_participant p " +
            "WHERE p.deleted = 0 AND p.user_id = #{userId}")
    List<Long> selectReadableScheduleIds(@Param("userId") Long userId);

    /**
     * 取某日程的全部有效参与人编号（含负责人与关注者），提醒收件人从这里出。
     */
    @Select("SELECT DISTINCT p.user_id FROM foray_schedule_participant p " +
            "WHERE p.deleted = 0 AND p.schedule_id = #{scheduleId}")
    List<Long> selectUserIdsByScheduleId(@Param("scheduleId") Long scheduleId);

    @Select("SELECT COUNT(1) FROM foray_schedule_participant p " +
            "WHERE p.deleted = 0 AND p.schedule_id = #{scheduleId} AND p.user_id = #{userId} " +
            "AND p.role = #{role}")
    Integer countByScheduleIdAndUserIdAndRole(@Param("scheduleId") Long scheduleId,
                                              @Param("userId") Long userId,
                                              @Param("role") Integer role);

    default int updateDeletedAt(Long id, LocalDateTime deletedAt) {
        ForayScheduleParticipantDO update = new ForayScheduleParticipantDO();
        update.setId(id);
        update.setDeletedAt(deletedAt);
        return updateById(update);
    }

}