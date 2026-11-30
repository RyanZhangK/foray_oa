package cn.foray.oa.server.dal.mysql.attendance;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendancePunchDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 考勤打卡 Mapper。
 *
 * <p>所有查询都带 {@code deleted = 0}（MyBatis-Plus 逻辑删除自动加），
 * 并按 {@code check_in_at} 升序返回——纯函数 {@code dayRows} 内部还会再排一次，
 * 但把顺序在 SQL 层定死，能让读代码的人一眼看出「同一段打卡的先后」。
 */
@Mapper
public interface ForayAttendancePunchMapper extends BaseMapperX<ForayAttendancePunchDO> {

    /**
     * 取某人某个时间区间内的打卡（区间左闭右开）。
     *
     * <p>区间用右开是刻意的：周一 00:00:00 的签到不该同时出现在上周和本周，
     * 否则两周边界上会出现重复计时。
     */
    default List<ForayAttendancePunchDO> selectListByUserAndRange(Long userId,
                                                                 LocalDateTime beginAt,
                                                                 LocalDateTime endAt) {
        return selectList(new LambdaQueryWrapper<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .ge(ForayAttendancePunchDO::getCheckInAt, beginAt)
                .lt(ForayAttendancePunchDO::getCheckInAt, endAt)
                .orderByAsc(ForayAttendancePunchDO::getCheckInAt));
    }

    /**
     * 取某个时间区间内<b>所有人</b>的打卡（区间左闭右开）。
     *
     * <p>只给周结算 Job 用：它要先把「这一周谁有过记录」捞出来，
     * 再决定要算哪些人——不必先去查一遍用户表。
     */
    default List<ForayAttendancePunchDO> selectListByRange(LocalDateTime beginAt, LocalDateTime endAt) {
        return selectList(new LambdaQueryWrapper<ForayAttendancePunchDO>()
                .ge(ForayAttendancePunchDO::getCheckInAt, beginAt)
                .lt(ForayAttendancePunchDO::getCheckInAt, endAt)
                .orderByAsc(ForayAttendancePunchDO::getCheckInAt));
    }

    /**
     * 取某人当前未闭合的打卡（签了到没签退）。
     *
     * <p>签退时用它定位要闭合哪一条。多人同时开着的极端情况按签到时刻倒序取最新一条，
     * 让「刚签到的先签退」成立，也让接口行为在测试里可复现。
     */
    default ForayAttendancePunchDO selectLatestOpen(Long userId) {
        return this.selectOne(new LambdaQueryWrapper<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .isNull(ForayAttendancePunchDO::getCheckOutAt)
                .orderByDesc(ForayAttendancePunchDO::getCheckInAt)
                .last("LIMIT 1"));
    }

    /**
     * 批量取若干人某个时间区间内的打卡（组长按组查看时一次查完，避免 N+1）。
     */
    default List<ForayAttendancePunchDO> selectListByUsersAndRange(Collection<Long> userIds,
                                                                  LocalDateTime beginAt,
                                                                  LocalDateTime endAt) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayAttendancePunchDO>()
                .in(ForayAttendancePunchDO::getUserId, userIds)
                .ge(ForayAttendancePunchDO::getCheckInAt, beginAt)
                .lt(ForayAttendancePunchDO::getCheckInAt, endAt)
                .orderByAsc(ForayAttendancePunchDO::getUserId)
                .orderByAsc(ForayAttendancePunchDO::getCheckInAt));
    }

    /**
     * 取某人某天的全部打卡，用于「今天已经签到了吗」这类判重。
     */
    default List<ForayAttendancePunchDO> selectListByUserAndDay(Long userId, LocalDateTime beginAt,
                                                               LocalDateTime endAt) {
        return selectListByUserAndRange(userId, beginAt, endAt);
    }

}