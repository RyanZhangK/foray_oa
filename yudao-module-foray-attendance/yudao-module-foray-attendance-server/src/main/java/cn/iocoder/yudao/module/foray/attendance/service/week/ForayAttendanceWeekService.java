package cn.iocoder.yudao.module.foray.attendance.service.week;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 周结算 Service 接口。
 */
public interface ForayAttendanceWeekService {

    /**
     * 结算某个用户某一周，返回本次落库的版本。
     *
     * <p>幂等：同一周、同一规则、同一打卡指纹已存在时，直接返回已有版本，不新增。
     *
     * @param userId    用户编号
     * @param weekStart 考勤周内任意一天（内部按周一归一化）
     * @param source    触发来源，见 {@code ForayAttendanceSettlementSourceEnum}
     */
    ForayAttendanceWeeklySummaryDO settleUserWeek(Long userId, LocalDate weekStart, Integer source);

    /**
     * 结算某租户某一周的全部用户。
     *
     * <p>单用户失败不会中断整批：失败的编号记进批次日志，其余照常结算。
     */
    ForayAttendanceSettleResultRespVO settleWeek(LocalDate weekStart, Integer source);

    /**
     * 正常周结算（NORMAL）：仅结算「上一自然周」、整租户；传入的周不是上一自然周时拒绝。
     *
     * <p>由独立调度入口（每周一次）调用，不得被每分钟全量重算替代。
     */
    ForayAttendanceSettleResultRespVO settleNormalWeek(LocalDate weekStart);

    /**
     * 漏算补偿（COMPENSATION）：在最近 {@code lookbackWeeks} 周回看窗口内，
     * 只补算「有考勤数据但尚无任何结算版本」的用户周；每批最多 {@code batchSize} 个用户周。
     *
     * <p>不重算已有版本、不扩大为全量历史扫描；剩余未处理数量写入 {@code remaining}。
     */
    ForayAttendanceSettleResultRespVO settleCompensation(int lookbackWeeks, int batchSize);

    /**
     * 变更重算（CHANGE_RECALC）：只处理「受影响且已有结算版本」的用户周，
     * 指纹/档位变化时才追加新版本，旧版本保持只读；未结算的用户周跳过。
     */
    ForayAttendanceSettleResultRespVO recalculateSettledUserWeeks(java.util.Collection<ForayAttendanceUserWeek> targets);

    /**
     * 只结算一个用户（手动补算用）。
     *
     * @param userId    用户编号
     * @param weekStart 周内任意一天，内部归一到周一
     * @param source    触发来源
     * @return 一次结算批次的结果（userTotal=1，便于前端统一展示）
     */
    ForayAttendanceSettleResultRespVO settleSingleUser(Long userId, LocalDate weekStart, Integer source);

    /**
     * 取本人某周的最新结算视图（无快照时先实时结算，失败才降级预览）。
     */
    ForayAttendanceWeekRespVO getMyWeek(LocalDate weekStart);

    /**
     * 拼装某用户某周的视图（最新快照 + 逐日明细 + 请假 + 值日）；没结算过的周返回实时预览且<b>不落库</b>。
     *
     * <p>提上接口是为了让「规则效果预览」能直接复用这一条拼装链路：预览必须与周视图同口径，
     * 否则「预览说会达标、点开周视图说不达标」这种自相矛盾迟早出现。
     */
    ForayAttendanceWeekRespVO buildWeekView(Long userId, LocalDate weekStart);

    /**
     * 周结算分页（每人每周默认只看最新版本）。
     *
     * <p>返回的是与 {@link #getMyWeek} 同构的周视图（settled / requiredHours / days / leaveDates / dutyUserIds
     * 全部有值），而不是只做了字段复制的 DO 快照——前端 {@code AttendanceWeekVO} 只有这一种形状。
     */
    PageResult<ForayAttendanceWeekRespVO> getWeekPage(ForayAttendanceWeekPageReqVO reqVO);

    /**
     * 取某用户某周的全部历史版本（新的在前），用于追溯。
     */
    List<ForayAttendanceWeekRespVO> getWeekVersions(Long userId, LocalDate weekStart);

    /**
     * 结算批次日志分页。
     */
    PageResult<ForayAttendanceSettlementLogDO> getSettlementLogPage(ForayAttendanceSettlementLogPageReqVO reqVO);

}
