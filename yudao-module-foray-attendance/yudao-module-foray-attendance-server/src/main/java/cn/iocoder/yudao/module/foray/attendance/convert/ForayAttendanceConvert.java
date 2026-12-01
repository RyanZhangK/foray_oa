package cn.iocoder.yudao.module.foray.attendance.convert;

import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;

import java.util.List;

/**
 * 考勤 DO → VO 转换。
 *
 * <p>字段名一一对应，用 {@link BeanUtils#toBeanList} 就行，不做 MapStruct——
 * 这一层没有字段变换逻辑，多一层生成代码只会增加编译期负担而没有收益。
 */
public class ForayAttendanceConvert {

    public static ForayAttendancePunchRespVO convert(ForayAttendancePunchDO bean) {
        return BeanUtils.toBean(bean, ForayAttendancePunchRespVO.class);
    }

    public static List<ForayAttendancePunchRespVO> convertPunchList(List<ForayAttendancePunchDO> list) {
        return BeanUtils.toBean(list, ForayAttendancePunchRespVO.class);
    }

    public static ForayAttendanceLeaveRespVO convert(ForayAttendanceLeaveDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceLeaveRespVO.class);
    }

    public static List<ForayAttendanceLeaveRespVO> convertLeaveList(List<ForayAttendanceLeaveDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceLeaveRespVO.class);
    }

    public static ForayAttendanceDutyRespVO convert(ForayAttendanceDutyDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceDutyRespVO.class);
    }

    public static List<ForayAttendanceDutyRespVO> convertDutyList(List<ForayAttendanceDutyDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceDutyRespVO.class);
    }

    public static ForayAttendanceRuleRespVO convert(ForayAttendanceRuleDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceRuleRespVO.class);
    }

    public static ForayAttendanceSettlementLogRespVO convert(ForayAttendanceSettlementLogDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceSettlementLogRespVO.class);
    }

    public static List<ForayAttendanceSettlementLogRespVO> convertLogList(List<ForayAttendanceSettlementLogDO> list) {
        return BeanUtils.toBean(list, ForayAttendanceSettlementLogRespVO.class);
    }

    public static ForayAttendanceWeekRespVO convert(ForayAttendanceWeeklySummaryDO bean) {
        return BeanUtils.toBean(bean, ForayAttendanceWeekRespVO.class);
    }

}
