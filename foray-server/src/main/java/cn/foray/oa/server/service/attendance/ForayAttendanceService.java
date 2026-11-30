package cn.foray.oa.server.service.attendance;

import cn.foray.oa.module.attendance.business.ForayAttendanceWeekSummary;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutyRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutySaveReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveSaveReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendancePunchRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceWeekRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayTeamWeekRespVO;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Foray 考勤 Service。
 *
 * <p>四条边界，写在这里是为了后面每个方法都照着做，而不是各自发挥：
 * <ol>
 *   <li><b>打卡</b>是事实录入：签到、签退各一次，一人同时最多一条未闭合会话；</li>
 *   <li><b>时长</b>永远现算：调 {@code ForayAttendanceCalculator.calcWeek}，
 *       任何接口都不接受「客户端传上来的时长」；</li>
 *   <li><b>周视图</b>分两种读法：本人看自己（{@link #getMyWeek}），
 *       组长看本组、维护员看全部（{@link #getTeamWeek}），跨组一律 1100009001；</li>
 *   <li><b>请假与值日</b>是给人维护的配置，不参与时长计算，只影响达标判定与展示。</li>
 * </ol>
 */
public interface ForayAttendanceService {

    // ========== 打卡 ==========

    /**
     * 签到：为登录人开一段打卡会话。
     *
     * <p>已有未闭合会话时拒绝（{@code ATTENDANCE_ALREADY_CHECKED_IN}）——不自动帮人签退，
     * 因为「忘签退」本身就是需要被看见的异常（用户拍板的严格口径）。
     *
     * @param userId 登录用户编号
     * @param remark 备注（补签说明等），可为空
     * @return 新建的打卡记录
     */
    ForayAttendancePunchRespVO checkIn(Long userId, String remark);

    /**
     * 签退：闭合最近一条未闭合会话。
     *
     * @param userId 登录用户编号
     * @param remark 备注，可为空
     * @return 闭合后的打卡记录
     */
    ForayAttendancePunchRespVO checkOut(Long userId, String remark);

    /**
     * 查某人当前是否处于「已签到未签退」状态。
     *
     * @param userId 用户编号
     * @return 未闭合会话；没有返回 {@code null}
     */
    ForayAttendancePunchRespVO getOpenPunch(Long userId);

    // ========== 周视图 ==========

    /**
     * 本人某一周的考勤（默认本周）。
     *
     * @param userId    登录用户编号
     * @param weekStart 考勤周任意一天；为空取本周
     * @return 周视图，含逐日明细与达标结论
     */
    ForayAttendanceWeekRespVO getMyWeek(Long userId, LocalDate weekStart);

    /**
     * 组长按组查看某一周：本组组员逐个一行。
     *
     * <p>跨组一律抛 {@code NO_DATA_PERMISSION}（1100009001）；维护员与站长可看全部组。
     *
     * @param userId       登录用户编号
     * @param deptId       目标组部门；为空时取登录人自己的组
     * @param weekStart    考勤周任意一天；为空取本周
     * @param includeEmpty 是否把「本周无任何记录」的人也列出来（默认列，否则看不出缺勤）
     * @return 团队周视图
     */
    ForayTeamWeekRespVO getTeamWeek(Long userId, Long deptId, LocalDate weekStart, boolean includeEmpty);

    /**
     * 纯计算入口：给定用户、周起点与上周快照，算出这一周的结算结论。
     *
     * <p>周视图与周结算 Job 共用它，保证「人看到的」与「落库的」是同一个函数算出来的。
     *
     * @param userId        用户编号
     * @param weekStart     周起点（传任意一天会被归一化到该周周一）
     * @param weekBase      周初快照
     * @param lastWeekHours 上周时长
     * @return 周结算结论
     */
    ForayAttendanceWeekSummary calcWeek(Long userId, LocalDate weekStart, java.math.BigDecimal weekBase,
                                        java.math.BigDecimal lastWeekHours);

    /**
     * 结算某一周：把参与人的绝对值时长写进 {@code foray_attendance_week}。
     *
     * <p>幂等合同（plan.md 6.3）：只写绝对值，不做累加；同一周重复触发写的是同一个答案，
     * {@code (user_id, week_start)} 唯一键兜住并发。返回本次写入的条数，供 Job 打印回执。
     *
     * @param weekStart 周起点（任意一天会被归一化成周一）
     * @return 本次实际写入/更新的行数
     */
    int settleWeek(LocalDate weekStart);

    // ========== 请假 ==========

    /**
     * 录入某人某天的请假（按天覆盖）。
     *
     * @param operatorId 操作人（登录用户；组长可代录本组）
     * @param reqVO      请假内容
     * @return 保存后的请假记录
     */
    ForayAttendanceLeaveRespVO saveLeave(Long operatorId, ForayAttendanceLeaveSaveReqVO reqVO);

    /**
     * 取消某人某天的请假。
     */
    void deleteLeave(Long operatorId, Long userId, LocalDate leaveDate);

    /**
     * 查询某人一段日期内的请假（左闭右开）。
     */
    List<ForayAttendanceLeaveRespVO> listMyLeave(Long userId, LocalDate beginDate, LocalDate endDateExclusive);

    /**
     * 组长按组查看一片区的请假。
     */
    List<ForayAttendanceLeaveRespVO> listTeamLeave(Long operatorId, Long deptId, LocalDate beginDate,
                                                   LocalDate endDateExclusive);

    // ========== 值日 ==========

    /**
     * 新增或修改值日登记（人员子表整体重建）。
     *
     * <p>登记方式是「按日期」还是「按星期」由 {@code ForayAttendanceDutyModeEnum.of} 判定，
     * 两者都填或都不填一律拒绝——不猜用户想表达哪一个。
     *
     * @param operatorId 操作人（登录用户；组长可维护本组）
     * @param reqVO      登记内容
     * @return 登记编号
     */
    Long saveDuty(Long operatorId, ForayDutySaveReqVO reqVO);

    /**
     * 删除值日登记（连带清理人员子表）。
     */
    void deleteDuty(Long operatorId, Long id);

    /**
     * 查某段日期内逐日的值日人员：按日期登记优先，其次按星期规则。
     *
     * <p>这是「两种登记方式都能查到」的对外入口：调用方给一段日期，
     * 拿回每一天的值日人员，不需要关心里面混了几种登记方式。
     *
     * @param beginDate       起始日期（含）
     * @param endDateExclusive 结束日期（不含）
     * @return 日期 → 值日人员编号，按日期升序
     */
    Map<LocalDate, List<Long>> listDutyRoster(LocalDate beginDate, LocalDate endDateExclusive);

    /**
     * 列出全部登记（含两种方式），供管理页维护。
     */
    List<ForayDutyRespVO> listDuty();

}