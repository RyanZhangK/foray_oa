package cn.foray.oa.server.dal.mysql.attendance;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日登记 Mapper（人员子表见 {@link ForayAttendanceDutyPersonMapper}）。
 *
 * <p>查询两种登记方式的路径刻意分开：按日期 {@link #selectListByDate}、
 * 按星期 {@link #selectListByWeekday}。谁优先由服务层的
 * {@code ForayAttendanceDutyModeEnum#preferDateRows} 决定——
 * Mapper 不预判业务优先级，读代码时不会出现「在 SQL 里藏着一条业务规则」。
 */
@Mapper
public interface ForayAttendanceDutyMapper extends BaseMapperX<ForayAttendanceDutyDO> {

    /**
     * 按具体日期取值日登记。
     */
    default List<ForayAttendanceDutyDO> selectListByDate(LocalDate dutyDate) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyDO>()
                .eq(ForayAttendanceDutyDO::getDutyDate, dutyDate)
                .orderByAsc(ForayAttendanceDutyDO::getSort)
                .orderByAsc(ForayAttendanceDutyDO::getId));
    }

    /**
     * 按星期取值日登记（1=周一 … 7=周日）。
     */
    default List<ForayAttendanceDutyDO> selectListByWeekday(Integer weekday) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyDO>()
                .eq(ForayAttendanceDutyDO::getWeekday, weekday)
                .orderByAsc(ForayAttendanceDutyDO::getSort)
                .orderByAsc(ForayAttendanceDutyDO::getId));
    }

    /**
     * 取日期区间内的值日登记（左闭右开），供「把这周的值日一次列出来」。
     */
    default List<ForayAttendanceDutyDO> selectListByDateRange(LocalDate beginDate, LocalDate endDateExclusive) {
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyDO>()
                .ge(ForayAttendanceDutyDO::getDutyDate, beginDate)
                .lt(ForayAttendanceDutyDO::getDutyDate, endDateExclusive)
                .orderByAsc(ForayAttendanceDutyDO::getDutyDate)
                .orderByAsc(ForayAttendanceDutyDO::getSort));
    }

    /**
     * 取全部按星期登记的规则（一共最多 7 组，量小，允许一次查完）。
     */
    default List<ForayAttendanceDutyDO> selectListWeekdayRules() {
        return selectList(new LambdaQueryWrapper<ForayAttendanceDutyDO>()
                .isNotNull(ForayAttendanceDutyDO::getWeekday)
                .orderByAsc(ForayAttendanceDutyDO::getWeekday)
                .orderByAsc(ForayAttendanceDutyDO::getSort));
    }

}
