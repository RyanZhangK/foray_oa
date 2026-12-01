package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日登记 Mapper。
 */
@Mapper
public interface ForayAttendanceDutyMapper extends BaseMapperX<ForayAttendanceDutyDO> {

    /**
     * 取某天的「按日期」值日行（优先级高）。
     */
    default List<ForayAttendanceDutyDO> selectListByDutyDate(LocalDate dutyDate) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceDutyDO>()
                .eq(ForayAttendanceDutyDO::getDutyDate, dutyDate)
                .orderByAsc(ForayAttendanceDutyDO::getSort)
                .orderByAsc(ForayAttendanceDutyDO::getId));
    }

    /**
     * 取某星的「按星期」长期规则行（回落用）。
     */
    default List<ForayAttendanceDutyDO> selectListByWeekday(Integer weekday) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceDutyDO>()
                .eq(ForayAttendanceDutyDO::getWeekday, weekday)
                .orderByAsc(ForayAttendanceDutyDO::getSort)
                .orderByAsc(ForayAttendanceDutyDO::getId));
    }

    /**
     * 判重：某天某人是否已有「按日期」值日。
     */
    default ForayAttendanceDutyDO selectByDutyDateAndUserId(LocalDate dutyDate, Long userId) {
        return selectOne(ForayAttendanceDutyDO::getDutyDate, dutyDate, ForayAttendanceDutyDO::getUserId, userId);
    }

    /**
     * 判重：某星期某人是否已有「按星期」值日。
     */
    default ForayAttendanceDutyDO selectByWeekdayAndUserId(Integer weekday, Long userId) {
        return selectOne(ForayAttendanceDutyDO::getWeekday, weekday, ForayAttendanceDutyDO::getUserId, userId);
    }

    /**
     * 值日分页（管理端 / 只读查询）。
     */
    default PageResult<ForayAttendanceDutyDO> selectPage(ForayAttendanceDutyPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceDutyDO>()
                .betweenIfPresent(ForayAttendanceDutyDO::getDutyDate, reqVO.getDutyDate())
                .eqIfPresent(ForayAttendanceDutyDO::getWeekday, reqVO.getWeekday())
                .eqIfPresent(ForayAttendanceDutyDO::getUserId, reqVO.getUserId())
                .orderByAsc(ForayAttendanceDutyDO::getDutyDate)
                .orderByAsc(ForayAttendanceDutyDO::getWeekday)
                .orderByAsc(ForayAttendanceDutyDO::getSort));
    }

}
