package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.List;

/**
 * 结算批次日志 Mapper。
 */
@Mapper
public interface ForayAttendanceSettlementLogMapper extends BaseMapperX<ForayAttendanceSettlementLogDO> {

    /**
     * 取某周的结算批次（新的在前）。
     */
    default List<ForayAttendanceSettlementLogDO> selectListByWeekStart(LocalDate weekStart) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceSettlementLogDO>()
                .eq(ForayAttendanceSettlementLogDO::getWeekStartDate, weekStart)
                .orderByDesc(ForayAttendanceSettlementLogDO::getId));
    }

    /**
     * 结算批次分页。
     */
    default PageResult<ForayAttendanceSettlementLogDO> selectPage(ForayAttendanceSettlementLogPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceSettlementLogDO>()
                .betweenIfPresent(ForayAttendanceSettlementLogDO::getWeekStartDate, reqVO.getWeekStartDate())
                .eqIfPresent(ForayAttendanceSettlementLogDO::getTriggerSource, reqVO.getTriggerSource())
                .orderByDesc(ForayAttendanceSettlementLogDO::getId));
    }

}
