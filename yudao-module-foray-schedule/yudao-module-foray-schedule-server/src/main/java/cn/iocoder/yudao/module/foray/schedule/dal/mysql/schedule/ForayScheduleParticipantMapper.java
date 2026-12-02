package cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleParticipantDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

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
     * <p><b>必须走逻辑删除，且必须同时改写 {@code user_key}</b>：参与人表带着
     * {@code uk_participant_schedule_user (user_key, deleted)} 唯一键。
     * MyBatis-Plus 的 {@code delete(wrapper)} 只会把 {@code deleted} 置 1，
     * {@code user_key} 原样保留——于是「改期 → 删掉参与人 → 再加回同一个人」第一次能过
     * （旧行是 {@code (key, 1)}，新行 {@code (key, 0)}），第二次就撞
     * {@code (key, 1)} 与更早那条已删行，直接 500。
     *
     * <p>因此这里不用 {@code delete(wrapper)}，改为显式 UPDATE：把 {@code deleted} 置 1 的同时
     * 把 {@code user_key} 改写成 {@code 原值#时间戳#主键}，让每一代已删行都拥有独立键值。
     *
     * @param scheduleId 日程编号
     * @param now        本次删除时刻，用于生成唯一后缀
     * @return 影响行数
     */
    @Update("UPDATE foray_schedule_participant "
            + "SET deleted = 1, update_time = #{now}, "
            + "    user_key = CONCAT(user_key, '#', DATE_FORMAT(#{now}, '%Y%m%d%H%i%s%f'), '#', id) "
            + "WHERE schedule_id = #{scheduleId} AND deleted = 0")
    int deleteByScheduleId(@Param("scheduleId") Long scheduleId, @Param("now") LocalDateTime now);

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

}