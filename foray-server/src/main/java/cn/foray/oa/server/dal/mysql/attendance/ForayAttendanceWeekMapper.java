package cn.foray.oa.server.dal.mysql.attendance;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceWeekDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 考勤周汇总 Mapper。
 *
 * <p>关键方法是 {@link #selectByUserAndWeek}：结算 Job 靠它判断「这一周有没有算过」，
 * 有就更新、没有就插入，配合 {@code uk_foray_attendance_week_user_start} 唯一键，
 * 重复触发只会把同一个绝对值再写一遍。
 */
@Mapper
public interface ForayAttendanceWeekMapper extends BaseMapperX<ForayAttendanceWeekDO> {

    /**
     * 取某人某一周（weekStart 为周一）的汇总。
     */
    default ForayAttendanceWeekDO selectByUserAndWeek(Long userId, LocalDate weekStart) {
        return selectOne(new LambdaQueryWrapper<ForayAttendanceWeekDO>()
                .eq(ForayAttendanceWeekDO::getUserId, userId)
                .eq(ForayAttendanceWeekDO::getWeekStart, weekStart));
    }

    /**
     * 取某人某几周的汇总（周视图一次取完，避免逐周查询）。
     */
    default List<ForayAttendanceWeekDO> selectListByUserAndWeeks(Long userId, Collection<LocalDate> weeks) {
        if (weeks == null || weeks.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayAttendanceWeekDO>()
                .eq(ForayAttendanceWeekDO::getUserId, userId)
                .in(ForayAttendanceWeekDO::getWeekStart, weeks)
                .orderByDesc(ForayAttendanceWeekDO::getWeekStart));
    }

    /**
     * 批量取若干人某一周的汇总（组长按组查看一次查完）。
     */
    default List<ForayAttendanceWeekDO> selectListByUsersAndWeek(Collection<Long> userIds, LocalDate weekStart) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayAttendanceWeekDO>()
                .in(ForayAttendanceWeekDO::getUserId, userIds)
                .eq(ForayAttendanceWeekDO::getWeekStart, weekStart)
                .orderByAsc(ForayAttendanceWeekDO::getUserId));
    }

    /**
     * 取某一周的全部汇总（周结算 Job 在「补算本周所有在册队员」时使用）。
     */
    default List<ForayAttendanceWeekDO> selectListByWeek(LocalDate weekStart) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceWeekDO>()
                .eq(ForayAttendanceWeekDO::getWeekStart, weekStart)
                .orderByAsc(ForayAttendanceWeekDO::getUserId));
    }

    /**
     * 取某周已结算的人数，供 Job 打印回执（不是业务判定，纯观测）。
     */
    @Select("SELECT COUNT(*) FROM foray_attendance_week WHERE week_start = #{weekStart} AND deleted = 0")
    int countByWeek(@Param("weekStart") LocalDate weekStart);

}