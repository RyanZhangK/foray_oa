package cn.iocoder.yudao.module.foray.attendance.service.leave;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeavePageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 请假 Service 接口。
 *
 * <p>请假是「出勤要求」里唯一的豁免来源：请假的那天不计异常，整周请假记为达标。
 * 所以这里只管请假事实，不管达标判定——判定在周结算里做，永远只有一处口径。
 */
public interface ForayAttendanceLeaveService {

    /**
     * 申请请假（只能给自己请，跨天自动展开成一天一行）。
     *
     * @return 实际落库的行数（= 请假天数）
     */
    int createLeave(ForayAttendanceLeaveCreateReqVO reqVO);

    /**
     * 撤回请假（按日期删除自己的一条请假）。
     */
    void deleteLeave(Long id);

    /**
     * 本人请假分页。
     */
    PageResult<ForayAttendanceLeaveDO> getMyLeavePage(ForayAttendanceLeavePageReqVO reqVO);

    /**
     * 管理端请假分页。
     */
    PageResult<ForayAttendanceLeaveDO> getLeavePage(ForayAttendanceLeavePageReqVO reqVO);

    /**
     * 取某用户某周的请假日期（周结算的输入）。
     */
    List<LocalDate> getLeaveDates(Long userId, LocalDate weekStart);

}
