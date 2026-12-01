package cn.foray.oa.server.service.attendance;

import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceHeatmapRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceRankRespVO;

import java.time.LocalDate;

/**
 * Foray 考勤报表（热力图 / 排行榜）。
 *
 * <p>与 {@code ForayAttendanceService}（签到 / 周视图 / 请假 / 值日）分开：
 * 那个服务管「今天怎么打卡、这周算几小时」，这个服务管「把已经算好的东西按任意区间摊开」。
 * 摊开时的按天切分<b>只调用</b> {@code ForayAttendanceCalculator.splitByDay}，
 * 不在这里另写一套切割逻辑——两套口径迟早会分叉，而分叉的那天没人发现。
 */
public interface ForayAttendanceReportService {

    /**
     * 逐日热力图。默认查本人；查他人需要团队视角权限且目标在调用者可见组内。
     *
     * @param operatorId 调用者用户编号
     * @param from       开始日期（含）
     * @param to         结束日期（含）
     * @param userId     目标用户，为空 = 本人
     */
    ForayAttendanceHeatmapRespVO getHeatmap(Long operatorId, LocalDate from, LocalDate to, Long userId);

    /**
     * 区间排行榜。{@code deptId} 省略时统计调用者可见组内全部成员，
     * 指定时必须在可见组内，否则 {@code 1_100_009_001}。
     *
     * @param operatorId 调用者用户编号
     * @param from       开始日期（含），为空 = 本月 1 日
     * @param to         结束日期（含），为空 = 今天
     * @param deptId     组部门编号，可为空
     */
    ForayAttendanceRankRespVO getRank(Long operatorId, LocalDate from, LocalDate to, Long deptId);

}