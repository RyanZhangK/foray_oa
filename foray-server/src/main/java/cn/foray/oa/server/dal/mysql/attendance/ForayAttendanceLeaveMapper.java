package cn.foray.oa.server.dal.mysql.attendance;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 请假 Mapper（按天）。
 *
 * <p>周结算只关心「这一周的七天里哪些天请了假」，所以主查询是
 * {@link #selectListByUserAndRange}——左闭右开，与打卡区间保持同一口径。
 */
@Mapper
public interface ForayAttendanceLeaveMapper extends BaseMapperX<ForayAttendanceLeaveDO> {

    /**
     * 取某人某个日期区间内的请假（左闭右开）。
     */
    default List<ForayAttendanceLeaveDO> selectListByUserAndRange(Long userId,
                                                                LocalDate beginDate,
                                                                LocalDate endDateExclusive) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, userId)
                .ge(ForayAttendanceLeaveDO::getLeaveDate, beginDate)
                .lt(ForayAttendanceLeaveDO::getLeaveDate, endDateExclusive)
                .orderByAsc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 取某个日期区间内<b>所有人</b>的请假（左闭右开），只给周结算 Job 用。
     */
    default List<ForayAttendanceLeaveDO> selectListByRange(LocalDate beginDate, LocalDate endDateExclusive) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .ge(ForayAttendanceLeaveDO::getLeaveDate, beginDate)
                .lt(ForayAttendanceLeaveDO::getLeaveDate, endDateExclusive)
                .orderByAsc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 批量取若干人某个日期区间内的请假（组长按组查看一次查完）。
     */
    default List<ForayAttendanceLeaveDO> selectListByUsersAndRange(Collection<Long> userIds,
                                                                  LocalDate beginDate,
                                                                  LocalDate endDateExclusive) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .in(ForayAttendanceLeaveDO::getUserId, userIds)
                .ge(ForayAttendanceLeaveDO::getLeaveDate, beginDate)
                .lt(ForayAttendanceLeaveDO::getLeaveDate, endDateExclusive)
                .orderByAsc(ForayAttendanceLeaveDO::getUserId)
                .orderByAsc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 取某人某天的请假（录入时判重，一天一条）。
     */
    default ForayAttendanceLeaveDO selectByUserAndDate(Long userId, LocalDate leaveDate) {
        return selectOne(new LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, userId)
                .eq(ForayAttendanceLeaveDO::getLeaveDate, leaveDate));
    }

    /**
     * 删除某人某天的请假（录入是「按天覆盖」，改类型直接覆盖）。
     */
    default int deleteByUserAndDate(Long userId, LocalDate leaveDate) {
        return delete(new LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, userId)
                .eq(ForayAttendanceLeaveDO::getLeaveDate, leaveDate));
    }

}