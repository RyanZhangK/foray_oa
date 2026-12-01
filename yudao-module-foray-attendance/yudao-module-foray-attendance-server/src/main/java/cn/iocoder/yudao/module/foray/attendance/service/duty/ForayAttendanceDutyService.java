package cn.iocoder.yudao.module.foray.attendance.service.duty;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.duty.vo.ForayAttendanceDutyPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDutyDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 值日 Service 接口。
 */
public interface ForayAttendanceDutyService {

    /**
     * 登记值日（按日期或按星期，一次一批人）。
     *
     * @return 新建的登记行数
     */
    int createDuty(ForayAttendanceDutyCreateReqVO reqVO);

    /**
     * 删除一条值日登记。
     */
    void deleteDuty(Long id);

    /**
     * 值日分页。
     */
    PageResult<ForayAttendanceDutyDO> getDutyPage(ForayAttendanceDutyPageReqVO reqVO);

    /**
     * 取某一天的实际值日安排：当天有「按日期」登记就用它，否则回落到同星期的长期规则。
     *
     * @param dutyDate 日期
     */
    ForayAttendanceDutyDayRespVO getDutyOfDay(LocalDate dutyDate);

    /**
     * 取某一天的生效值日人员编号（供周视图拼装）。
     */
    List<Long> getDutyUserIdsOfDay(LocalDate dutyDate);

}
