package cn.iocoder.yudao.module.foray.attendance.service.week;

import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceDayRow;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchEvent;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceWeekSummary;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleResolution;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 周视图的「未结算预览」：同一套纯函数，但结果只用于展示、<b>不落库</b>。
 *
 * <p>为什么要有它：用户在本周中途打开页面时，本周当然还没结算（结算在下周一凌晨跑）。
 * 如果此时什么都不显示，用户会以为「我打的卡没了」；如果此时落库，又会把「预览」当成「结论」，
 * 导致周结算的追加版本凭空多出一堆。折中的做法是：用与结算完全相同的口径现算一遍，
 * 明确标 {@code settled = false}，前端据此显示「本周待结算（预览）」。
 */
final class ForayAttendanceConvertSupport {

    private ForayAttendanceConvertSupport() {
    }

    /**
     * 现算一周视图（不落库）。
     */
    static ForayAttendanceWeekRespVO preview(Long userId, LocalDate weekStart,
                                             ForayAttendancePunchMapper punchMapper,
                                             ForayAttendanceLeaveMapper leaveMapper,
                                             ForayAttendanceRuleService ruleService) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        // 档位按人解析（与结算路径同一个入口），否则预览与结算会给出两个人的阈值。
        // 解析结果是「命中哪条档位 + 档位原值 + 命中依据」，三样都要回填到视图：
        // 契约 §3 承诺了 grade / matchedBy / ruleId，只留 minutes 会让这三个字段永远是 null，
        // 前端就解释不了「为什么我的要求是 25 小时」。
        ForayAttendanceRuleResolution resolution = ruleService.resolveForUser(userId);
        int baseRequiredMinutes = resolution.minutes();
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserIdAndTimeRange(userId,
                ForayAttendanceCalculator.pairWindowBegin(start),
                ForayAttendanceCalculator.weekEndExclusive(start));
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserIdAndDateRange(userId, start, end);
        List<LocalDate> leaveDates = new ArrayList<>(leaves.size());
        for (ForayAttendanceLeaveDO leave : leaves) {
            leaveDates.add(leave.getLeaveDate());
        }
        // 请假折算：预览与结算必须同口径，否则「未结算时显示达标、结算后变不达标」
        int requiredMinutes = ForayAttendanceWeekServiceImpl.effectiveMinutesOf(baseRequiredMinutes, leaveDates, start);
        List<ForayAttendancePunchEvent> events = new ArrayList<>(punches.size());
        for (ForayAttendancePunchDO punch : punches) {
            events.add(ForayAttendancePunchEvent.of(punch.getId(), punch.getPunchTime(), punch.getPunchType()));
        }
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.pairWindowBegin(start),
                ForayAttendanceCalculator.weekEndExclusive(start));
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, leaveDates, start,
                requiredMinutes, BigDecimal.ZERO, BigDecimal.ZERO);

        ForayAttendanceWeekRespVO respVO = new ForayAttendanceWeekRespVO();
        respVO.setUserId(userId);
        respVO.setWeekStartDate(summary.weekStart());
        respVO.setWeekEndDate(summary.weekEnd());
        respVO.setSettled(false);
        respVO.setWorkedHours(summary.totalHours());
        respVO.setWorkedMinutes(summary.totalMinutes());
        // 预览不落库，但两个阈值都要给：前端「档位 30 小时 / 本周要求 24 小时」两个数字都要能显示
        respVO.setBaseRequiredMinutes(baseRequiredMinutes);
        respVO.setRequiredMinutesPerWeek(requiredMinutes);
        // 档位三件套：命中哪条档位、为什么命中、用了哪条规则
        respVO.setGrade(resolution.grade());
        respVO.setMatchedBy(resolution.matchedBy());
        respVO.setRuleId(resolution.ruleId());
        // 口径版本（spec §2）：预览按「当前口径」现算，所以标识就是当前口径；
        // 已结算的周视图不走这里，读的是快照里落下的那个口径
        respVO.setCaliber(ForayAttendanceCaliber.currentCode());
        respVO.setCaliberDesc(ForayAttendanceCaliber.CURRENT.getDesc());
        respVO.setRequiredHours(summary.threshold());
        respVO.setMetRequired(summary.ok());
        // OA-11b：未结算预览也给出同一套三口径，避免「预览说达标、结算后变不达标」
        ForayAttendanceWeekServiceImpl.applyMinutesCalibers(respVO, summary.totalMinutes(), requiredMinutes);
        respVO.setOnLeave(summary.onLeave());
        respVO.setLeaveDays(summary.leaveDays());
        respVO.setAnomalyDays(summary.anomalyCount());
        respVO.setPunchFingerprint(ForayAttendanceCalculator.fingerprint(sessions, leaveDates));
        respVO.setLeaveDates(leaveDates);
        List<ForayAttendanceWeekRespVO.DayRow> days = new ArrayList<>(ForayAttendanceCalculator.WEEK_DAYS);
        for (ForayAttendanceDayRow row : summary.dayRows()) {
            ForayAttendanceWeekRespVO.DayRow day = BeanUtils.toBean(row, ForayAttendanceWeekRespVO.DayRow.class);
            day.setWorkedHours(row.hours());
            day.setAnomalySessions(row.openSessions());
            day.setWeekday(ForayAttendanceCalculator.weekdayOf(row.day()));
            day.setOnLeave(leaveDates.contains(row.day()));
            days.add(day);
        }
        respVO.setDays(days);
        return respVO;
    }

}