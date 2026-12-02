package cn.iocoder.yudao.module.foray.attendance.service.week;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.mybatis.core.util.MyBatisUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceDayRow;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchEvent;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceWeekSummary;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettlementLogPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDayRowDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDayRowMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceSettlementLogMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import cn.iocoder.yudao.module.foray.attendance.service.duty.ForayAttendanceDutyService;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleServiceImpl;
import com.baomidou.mybatisplus.core.metadata.IPage;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.WEEK_START_INVALID;

/**
 * 周结算 Service 实现。
 *
 * <p>这是整个模块的核心，所有结论都在这里落库。三条设计约束贯穿全文：
 *
 * <ol>
 *   <li><b>只追加</b>：结算不 UPDATE 也不 DELETE 任何已存在的版本。重算 = 写新版本，
 *       旧版本原样保留，配合 {@link ForayAttendanceDayRowDO} 的逐日明细，
 *       「上周为什么算成 28 小时」这个问题任何一天都能原样回答。</li>
 *   <li><b>可复现</b>：结论完全由「打卡集合 + 请假集合 + 规则阈值」决定（纯函数），
 *       并把三者的指纹 {@code punch_fingerprint} 存下来。指纹未变 → 不新增版本；
 *       指纹变了 → 追加版本。所以定时任务重复触发、补录后重跑、人工点「立即结算」都是安全的。</li>
 *   <li><b>失败隔离</b>：批量结算中单个用户抛异常只记进 {@code failed_user_ids}，
 *       不影响其他人。整批失败往往是最难查的那种事故，宁可让批次日志明确列出失败者。</li>
 * </ol>
 */
@Service
@Slf4j
public class ForayAttendanceWeekServiceImpl implements ForayAttendanceWeekService {

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;

    @Resource
    private ForayAttendanceWeeklySummaryMapper summaryMapper;

    @Resource
    private ForayAttendanceDayRowMapper dayRowMapper;

    @Resource
    private ForayAttendanceSettlementLogMapper settlementLogMapper;

    @Resource
    private ForayAttendanceRuleService ruleService;

    @Resource
    private ForayAttendanceDutyService dutyService;

    // ==================== 单用户结算 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ForayAttendanceWeeklySummaryDO settleUserWeek(Long userId, LocalDate weekStart, Integer source) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        // 1) 规则：阈值来自规则表，纯函数只接收参数（不在代码里写死 30 小时）
        ForayAttendanceRuleDO rule = ruleService.getEffectiveRule();
        int requiredMinutes = rule == null || rule.getRequiredMinutesPerWeek() == null
                ? ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES
                : rule.getRequiredMinutesPerWeek();
        // 2) 打卡与请假：本周的全部事实
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserIdAndTimeRange(userId,
                ForayAttendanceCalculator.pairWindowBegin(start),
                ForayAttendanceCalculator.weekEndExclusive(start));
        List<LocalDate> leaveDates = new ArrayList<>();
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserIdAndDateRange(userId,
                start, start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L));
        for (ForayAttendanceLeaveDO leave : leaves) {
            leaveDates.add(leave.getLeaveDate());
        }
        // 3) 纯函数：把事实换算成结论（可复现，无 IO）
        List<ForayAttendancePunchEvent> events = new ArrayList<>(punches.size());
        for (ForayAttendancePunchDO punch : punches) {
            events.add(ForayAttendancePunchEvent.of(punch.getId(), punch.getPunchTime(), punch.getPunchType()));
        }
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairPunches(events,
                ForayAttendanceCalculator.pairWindowBegin(start),
                ForayAttendanceCalculator.weekEndExclusive(start));
        ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(sessions, leaveDates, start,
                requiredMinutes, BigDecimal.ZERO, BigDecimal.ZERO);
        String fingerprint = ForayAttendanceCalculator.fingerprint(sessions, leaveDates);
        // 4) 幂等：指纹 + 规则都没变 → 复用已有版本，不新增
        ForayAttendanceWeeklySummaryDO existing = summaryMapper.selectByFingerprint(userId, start,
                requiredMinutes, fingerprint);
        if (existing != null) {
            log.info("[settleUserWeek][用户({}) 周({}) 指纹({}) 未变，复用版本({})]",
                    userId, start, shortHex(fingerprint), existing.getCalculationVersion());
            return existing;
        }
        // 5) 追加版本
        Integer maxVersion = 0;
        List<ForayAttendanceWeeklySummaryDO> versions = summaryMapper.selectListByUserIdAndWeekStart(userId, start);
        for (ForayAttendanceWeeklySummaryDO version : versions) {
            if (version.getCalculationVersion() != null && version.getCalculationVersion() > maxVersion) {
                maxVersion = version.getCalculationVersion();
            }
        }
        LocalDateTime now = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        ForayAttendanceWeeklySummaryDO record = ForayAttendanceWeeklySummaryDO.builder()
                .userId(userId)
                .weekStartDate(summary.weekStart())
                .weekEndDate(summary.weekEnd())
                .calculationVersion(maxVersion + 1)
                // L1：规则表整行缺失时写 0 哨兵而不是 NULL——快照必须能回答「这条结论用了哪条规则」，
                // NULL 既不可追溯，也让 rule_id NOT NULL 的约束落空
                .ruleId(rule == null || rule.getId() == null
                        ? ForayAttendanceRuleServiceImpl.FALLBACK_RULE_ID : rule.getId())
                .requiredMinutesPerWeek(requiredMinutes)
                .workedMinutes(summary.totalMinutes())
                .workedHours(summary.totalHours())
                .anomalyMinutes(0)
                .anomalyDays(summary.anomalyCount())
                .leaveDays(summary.leaveDays())
                .onLeave(summary.onLeave())
                .metRequired(summary.ok())
                .punchFingerprint(fingerprint)
                .settlementSource(source)
                .build();
        record.setCreateTime(now);
        try {
            summaryMapper.insert(record);
        } catch (DuplicateKeyException ex) {
            // 并发结算（Job 与手动同时跑）撞唯一键：回查赢家版本，语义上等价于「别人刚算过」
            ForayAttendanceWeeklySummaryDO winner = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
            log.warn("[settleUserWeek][用户({}) 周({}) 并发结算撞唯一键，回落至版本({})]",
                    userId, start, winner == null ? null : winner.getCalculationVersion());
            if (winner == null) {
                throw ex;
            }
            return winner;
        }
        // 6) 逐日明细：同一版本固定 7 行，与 summary 一一对应
        Set<LocalDate> leaveSet = new LinkedHashSet<>(leaveDates);
        for (ForayAttendanceDayRow dayRow : summary.dayRows()) {
            ForayAttendanceDayRowDO rowDO = ForayAttendanceDayRowDO.builder()
                    .summaryId(record.getId())
                    .userId(userId)
                    .workDate(dayRow.day())
                    .workedHours(dayRow.hours())
                    .workedSeconds(toSeconds(dayRow.hours()))
                    .anomalySessions(dayRow.openSessions())
                    .firstCheckInAt(dayRow.firstCheckInAt())
                    .lastCheckOutAt(dayRow.lastCheckOutAt())
                    .build();
            rowDO.setCreateTime(now);
            dayRowMapper.insert(rowDO);
            if (leaveSet.contains(dayRow.day())) {
                log.debug("[settleUserWeek][用户({}) 日期({}) 为请假]", userId, dayRow.day());
            }
        }
        log.info("[settleUserWeek][用户({}) 周({}) 新增版本({})：{} 分钟 / 要求 {} 分钟，达标={}，异常 {} 天]",
                userId, start, record.getCalculationVersion(), summary.totalMinutes(), requiredMinutes,
                summary.ok(), summary.anomalyCount());
        return record;
    }

    // ==================== 批量结算 ====================

    @Override
    public ForayAttendanceSettleResultRespVO settleWeek(LocalDate weekStart, Integer source) {
        if (weekStart == null) {
            throw exception(WEEK_START_INVALID);
        }
        return settleWeekForTenant(weekStart, source, TenantContextHolder.getTenantId());
    }

    /**
     * 以指定租户为上下文结算某一周（Job 使用）。
     *
     * @param weekStart 考勤周内任意一天
     * @param source    触发来源
     * @param tenantId  租户编号；{@code null} 表示沿用当前上下文
     */
    public ForayAttendanceSettleResultRespVO settleWeekForTenant(LocalDate weekStart, Integer source, Long tenantId) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        LocalDateTime startTime = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        ForayAttendanceSettleResultRespVO result = new ForayAttendanceSettleResultRespVO();
        result.setWeekStartDate(start);
        result.setTriggerSource(source);
        result.setStartTime(startTime);
        // 参与结算的人：本周有打卡的人 ∪ 本周有请假的人。只有这两类人的「出勤结论」才有意义；
        // 从 system 模块拉全员名单是另一条代价很高的 RPC，而且会把从未使用过考勤的人全部算成「0 小时未达标」。
        List<Long> userIds = resolveSettleUserIds(start, tenantId);
        int created = 0;
        int reused = 0;
        List<Long> failed = new ArrayList<>();
        for (Long userId : userIds) {
            try {
                ForayAttendanceWeeklySummaryDO before = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
                ForayAttendanceWeeklySummaryDO after = settleUserWeek(userId, start, source);
                if (before != null && after != null && before.getId() != null
                        && before.getId().equals(after.getId())) {
                    reused++;
                } else {
                    created++;
                }
            } catch (Exception ex) {
                // 单用户失败隔离：整批不能因为一个人（数据脏、规则缺失等）而全挂
                log.error("[settleWeekForTenant][用户({}) 周({}) 结算失败]", userId, start, ex);
                failed.add(userId);
            }
        }
        LocalDateTime endTime = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        result.setUserTotal(userIds.size());
        result.setCreatedVersions(created);
        result.setReusedVersions(reused);
        result.setFailedUsers(failed.size());
        result.setFailedUserIds(failed);
        result.setEndTime(endTime);
        // 批次日志：即使一个人都没结算，也要留一行——「Job 跑了但没数据」和「Job 没跑」必须能区分
        ForayAttendanceSettlementLogDO logDO = ForayAttendanceSettlementLogDO.builder()
                .weekStartDate(start)
                .triggerSource(source)
                .userTotal(userIds.size())
                .createdVersions(created)
                .reusedVersions(reused)
                .failedUserIds(CollUtil.isEmpty(failed) ? ""
                        : failed.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(""))
                .startTime(startTime)
                .endTime(endTime)
                .build();
        logDO.setCreateTime(endTime);
        settlementLogMapper.insert(logDO);
        log.info("[settleWeekForTenant][周({}) 结算完成：人数 {}，新增版本 {}，复用 {}，失败 {}]",
                start, userIds.size(), created, reused, failed.size());
        return result;
    }

    /**
     * 解析本周需要结算的人：有打卡的人 ∪ 有请假的人（去重、稳定排序）。
     *
     * <p><b>不按 tenant_id 过滤</b>：本系统单组织部署，取不到租户上下文，
     * 带租户条件会让名单恒空（详见 Mapper 注释）。参数 {@code tenantId} 保留仅为日志可读性，
     * 不参与查询。
     */
    private List<Long> resolveSettleUserIds(LocalDate weekStart, Long tenantId) {
        LocalDateTime from = ForayAttendanceCalculator.weekBegin(weekStart);
        LocalDateTime to = ForayAttendanceCalculator.weekEndExclusive(weekStart);
        Set<Long> userIds = new LinkedHashSet<>();
        for (Long userId : punchMapper.selectDistinctUserIdsByTimeRange(from, to)) {
            if (userId != null) {
                userIds.add(userId);
            }
        }
        for (Long userId : leaveMapper.selectDistinctUserIdsByDateRange(weekStart,
                weekStart.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L))) {
            if (userId != null) {
                userIds.add(userId);
            }
        }
        List<Long> sorted = new ArrayList<>(userIds);
        sorted.sort(Long::compareTo);
        return sorted;
    }

    // ==================== 查询 ====================

    @Override
    public ForayAttendanceSettleResultRespVO settleSingleUser(Long userId, LocalDate weekStart, Integer source) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        ForayAttendanceSettleResultRespVO respVO = new ForayAttendanceSettleResultRespVO();
        respVO.setWeekStartDate(start);
        respVO.setTriggerSource(source);
        respVO.setUserTotal(1);
        respVO.setCreatedVersions(0);
        respVO.setReusedVersions(0);
        respVO.setFailedUsers(0);
        respVO.setFailedUserIds(new ArrayList<>());
        respVO.setStartTime(LocalDateTime.now(ForayAttendanceCalculator.ZONE));
        try {
            // 「新增 or 复用」用调用前后最新版本 id 是否变化判断，与整租户结算同一口径
            ForayAttendanceWeeklySummaryDO before = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
            ForayAttendanceWeeklySummaryDO after = settleUserWeek(userId, start, source);
            boolean reused = before != null && before.getId() != null && before.getId().equals(after.getId());
            respVO.setCreatedVersions(reused ? 0 : 1);
            respVO.setReusedVersions(reused ? 1 : 0);
        } catch (Exception ex) {
            // 与整租户结算一致：单用户失败也只记录，不把整次请求打成 500
            log.error("[settleSingleUser][周({}) 用户({}) 结算失败]", start, userId, ex);
            respVO.setFailedUsers(1);
            respVO.setFailedUserIds(new ArrayList<>(List.of(userId)));
        }
        respVO.setEndTime(LocalDateTime.now(ForayAttendanceCalculator.ZONE));
        return respVO;
    }

    @Override
    public ForayAttendanceWeekRespVO getMyWeek(LocalDate weekStart) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        try {
            // 契约（spec §4）：本人某周「实时结算」——先 settle 生成/复用快照再返回。
            // settle 是幂等的：指纹未变直接复用已有版本，所以刷新页面不会涨版本号。
            settleUserWeek(userId, start, ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
        } catch (Exception ex) {
            // settle 失败（规则缺失、数据脏、并发冲突）时降级为下面的只读预览：看得到数字，
            // 但明确 settled=false。settleUserWeek 自身带事务，异常已回滚，这里只是读取。
            log.warn("[getMyWeek][用户({}) 周({}) 实时结算失败，降级为只读预览]", userId, start, ex);
        }
        return buildWeekView(userId, start);
    }

    @Override
    public PageResult<ForayAttendanceWeeklySummaryDO> getWeekPage(ForayAttendanceWeekPageReqVO reqVO) {
        // 只返回每人每周的最新版本：条件已经下推成 SQL 子查询（见 Mapper.selectLatestVersionPage），
        // 因此 total 与实际返回的 list 语义一致，也不会每行再查一次（原实现是 N+1 且会出空页）
        //
        // 必须显式把 IPage 作为第一个参数传进去：MyBatis-Plus 的分页插件只认这个方法签名，
        // 少了它查询照跑但不分页、也不映射结果（返回 null），管理端页面会直接抛 NPE。
        IPage<ForayAttendanceWeeklySummaryDO> page = MyBatisUtils.buildPage(reqVO);
        summaryMapper.selectLatestVersionPage(page, reqVO);
        return new PageResult<>(page.getRecords(), page.getTotal());
    }

    @Override
    public List<ForayAttendanceWeeklySummaryDO> getWeekVersions(Long userId, LocalDate weekStart) {
        return summaryMapper.selectListByUserIdAndWeekStart(userId, ForayAttendanceCalculator.weekStartOf(weekStart));
    }

    @Override
    public PageResult<ForayAttendanceSettlementLogDO> getSettlementLogPage(ForayAttendanceSettlementLogPageReqVO reqVO) {
        return settlementLogMapper.selectPage(reqVO);
    }

    /**
     * 拼装某用户某周的视图：最新结算快照 + 逐日明细 + 请假日期 + 值日。
     *
     * <p>没结算过的周也要能看：此时 {@code settled = false}，明细从打卡现算一遍供预览，
     * 但<b>不落库</b>——预览的数字不算结论，避免「看了一眼就有了结论」的错觉。
     */
    public ForayAttendanceWeekRespVO buildWeekView(Long userId, LocalDate weekStart) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        ForayAttendanceWeeklySummaryDO summary = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
        ForayAttendanceWeekRespVO respVO;
        if (summary == null) {
            respVO = ForayAttendanceConvertSupport.preview(userId, start, punchMapper, leaveMapper, ruleService);
        } else {
            respVO = BeanUtils.toBean(summary, ForayAttendanceWeekRespVO.class);
            respVO.setSummaryId(summary.getId());
            respVO.setSettled(true);
            respVO.setSettledAt(summary.getCreateTime());
            respVO.setRequiredHours(ForayAttendanceCalculator.minutesToHours(
                    summary.getRequiredMinutesPerWeek() == null
                            ? ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES
                            : summary.getRequiredMinutesPerWeek()));
        }
        // 请假日期：快照视图与预览视图必须同口径，否则同一字段在「已结算/未结算」下语义不同
        List<LocalDate> leaveDates = new ArrayList<>();
        for (ForayAttendanceLeaveDO leave : leaveMapper.selectListByUserIdAndDateRange(userId, start,
                start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L))) {
            if (leave.getLeaveDate() != null) {
                leaveDates.add(leave.getLeaveDate());
            }
        }
        respVO.setLeaveDates(leaveDates);
        List<ForayAttendanceDayRowDO> dayRows = summary == null ? List.of()
                : dayRowMapper.selectListBySummaryId(summary.getId());
        if (!dayRows.isEmpty()) {
            List<ForayAttendanceWeekRespVO.DayRow> days = new ArrayList<>(dayRows.size());
            for (ForayAttendanceDayRowDO dayRow : dayRows) {
                ForayAttendanceWeekRespVO.DayRow day = BeanUtils.toBean(dayRow, ForayAttendanceWeekRespVO.DayRow.class);
                day.setWeekday(ForayAttendanceCalculator.weekdayOf(dayRow.getWorkDate()));
                // M6：day_row 表里没有请假列，用本周请假日期回填，让两个分支的 onLeave 语义一致
                day.setOnLeave(leaveDates.contains(dayRow.getWorkDate()));
                days.add(day);
            }
            respVO.setDays(days);
        }
        respVO.setDutyUserIds(dutyService.getDutyUserIdsOfDay(LocalDate.now(ForayAttendanceCalculator.ZONE)));
        return respVO;
    }

    private static String shortHex(String fingerprint) {
        return fingerprint == null || fingerprint.length() <= 8 ? fingerprint : fingerprint.substring(0, 8);
    }

    private static Integer toSeconds(BigDecimal hours) {
        if (hours == null) {
            return 0;
        }
        // 小时（4 位小数）→ 秒：保留 0.36 秒的精度，足够，且不会溢出 Integer
        return hours.multiply(ForayAttendanceCalculator.SECONDS_PER_HOUR)
                .setScale(0, RoundingMode.HALF_UP).intValue();
    }

}