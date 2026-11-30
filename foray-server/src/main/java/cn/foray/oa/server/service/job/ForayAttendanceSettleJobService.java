package cn.foray.oa.server.service.job;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.server.job.ForayAttendanceSettleJob;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_SETTLE_WEEK_NOT_FINISHED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;

/**
 * 考勤周结算的「带操作人」入口。
 *
 * <p>Job 自己跑的时候没有操作人，直接调 {@link ForayAttendanceSettleJob#settleNow(LocalDate)}；
 * 而人在管理端按按钮的时候有操作人，必须先过权限门：只有能看全部组的人（站长 / 维护员）
 * 才能补算——补算会覆写所有人的周汇总，这不是组长该有的权力。
 *
 * <p>另加一条时间约束：只允许结算<b>已经结束的周</b>。本周还在进行中，
 * 中途结算出来的「0 小时」会在下一个人签到后被覆写，坑的是看报表的人。
 */
@Service
public class ForayAttendanceSettleJobService {

    private static final ZoneId ZONE = ZoneId.of(ForayAttendanceCalculator.ZONE_ID);

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private ForayAttendanceSettleJob settleJob;

    /**
     * 以某个操作人的身份补算某一周。
     *
     * @param operatorId 操作人（登录用户）
     * @param week       目标周内任意一天；为空表示上一周
     * @return 本次写入的行数
     */
    public int settleAsOperator(Long operatorId, LocalDate week) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
        if (!scope.isAllGroups()) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        LocalDate today = LocalDate.now(ZONE);
        LocalDate currentWeekStart = ForayAttendanceCalculator.weekStartOf(today);
        LocalDate targetWeekStart = week == null
                ? currentWeekStart.minusWeeks(1)
                : ForayAttendanceCalculator.weekStartOf(week);
        if (!targetWeekStart.isBefore(currentWeekStart)) {
            throw new ServiceException(ATTENDANCE_SETTLE_WEEK_NOT_FINISHED);
        }
        return settleJob.settleNow(targetWeekStart);
    }

}