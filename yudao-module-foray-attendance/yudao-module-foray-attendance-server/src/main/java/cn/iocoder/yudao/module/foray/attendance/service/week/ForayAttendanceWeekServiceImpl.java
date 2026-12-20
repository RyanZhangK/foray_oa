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

import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceSettlementLogDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceDayRowMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceSettlementLogMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import cn.iocoder.yudao.module.foray.attendance.service.duty.ForayAttendanceDutyService;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleResolution;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import com.baomidou.mybatisplus.core.metadata.IPage;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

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

    /**
     * 自身代理：settleUsers / settleSingleUser / getMyWeek / recalculateSettledUserWeeks 内部调用
     * settleUserWeek 时必须经过 Spring 事务代理。若用 this 直调，{@code @Transactional} 会被绕过，
     * summary 与 7 行 dayRow 不在同一事务（R2）。@Lazy 用于打破自引用循环依赖。
     */
    @Resource
    @Lazy
    private ForayAttendanceWeekService self;

    // ==================== 单用户结算 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ForayAttendanceWeeklySummaryDO settleUserWeek(Long userId, LocalDate weekStart, Integer source) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        // 1) 档位：阈值来自「按人解析出的档位」，纯函数只接收参数（不在代码里写死 30 小时）
        ForayAttendanceRuleResolution resolution = ruleService.resolveForUser(userId);
        int baseRequiredMinutes = resolution.minutes();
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
        // 3) 请假折算阈值。折算必须放在这一层：它同时看得到「档位」和「本周请假列表」，
        //    而 Calculator 是纯函数，只认传进来的 requiredMinutes（规格 §5：不在纯函数里查规则）
        int requiredMinutes = effectiveMinutesOf(baseRequiredMinutes, leaveDates, start);
        // 4) 纯函数：把事实换算成结论（可复现，无 IO）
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
        // 5) 幂等：与「最新版本」比对指纹 + 档位，完全一致才复用，否则追加版本（见 Mapper 的 P0-1 说明）
        ForayAttendanceWeeklySummaryDO existing = summaryMapper.selectByFingerprint(userId, start,
                resolution.ruleId(), baseRequiredMinutes, requiredMinutes, fingerprint);
        if (existing != null) {
            log.info("[settleUserWeek][用户({}) 周({}) 指纹({}) 未变，复用版本({})]",
                    userId, start, shortHex(fingerprint), existing.getCalculationVersion());
            return existing;
        }
        // 6) 追加版本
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
                // NULL 既不可追溯，也让 rule_id NOT NULL 的约束落空（哨兵值由 resolveForUser 统一给出）
                .ruleId(resolution.ruleId())
                // P0-1：命中依据必须是「结算当时的结论」，随快照一起落库。
                // 不现查规则推断：挂靠关系一调整，上周「为什么用这档」的答案就没了；
                // 现查还会随改配置篡改历史（规格 §2：结论不可追溯篡改）。
                // 它不进幂等指纹——指纹命中复用旧版本时，本列也沿用旧版本，因为结论没变。
                .matchedBy(resolution.matchedBy())
                // P1-3：结算当时的档位键，同样落库。规则后来改名/改档，历史行仍显示当时的档位；
                // 加列之前的历史行为 NULL，读侧如实返回 null（「未记录」），不回落成 'default'。
                .grade(resolution.grade())
                // P1-2：口径版本。口径属于结论的一部分（同一份打卡在 > 与 >= 下结论可能不同），
                // 所以跟着结算一起写死；本版本起一律 'gte'，迁移时给历史行打过 'gt'。
                .caliber(ForayAttendanceCaliber.currentCode())
                // 两列语义不同，都要写：
                // base = 档位原值（未折算），required = 本周实际适用（已按请假折算）。
                // 只存折算后的值，就没法回答「这周本来该干多少」，也没法区分「档位变了」和「请了假」
                .baseRequiredMinutesPerWeek(baseRequiredMinutes)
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
        // 7) 逐日明细：同一版本固定 7 行，与 summary 一一对应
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
        log.info("[settleUserWeek][用户({}) 周({}) 新增版本({})：{} 分钟 / 要求 {} 分钟（档位 {}，规则 {} 命中 {}），"
                        + "达标={}，异常 {} 天]",
                userId, start, record.getCalculationVersion(), summary.totalMinutes(), requiredMinutes,
                baseRequiredMinutes, resolution.ruleId(), resolution.matchedBy(), summary.ok(),
                summary.anomalyCount());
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
     * 以指定租户为上下文结算某一周（手动整租户入口）；场景按契约 §6.9 的手动规则逐用户判定。
     *
     * @param weekStart 考勤周内任意一天
     * @param source    触发来源
     * @param tenantId  租户编号；{@code null} 表示沿用当前上下文
     */
    public ForayAttendanceSettleResultRespVO settleWeekForTenant(LocalDate weekStart, Integer source, Long tenantId) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        List<Long> userIds = resolveSettleUserIds(start, tenantId);
        return settleUsers(start, userIds, source, null, true);
    }

    @Override
    public ForayAttendanceSettleResultRespVO settleNormalWeek(LocalDate weekStart) {
        LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(LocalDate.now(ForayAttendanceCalculator.ZONE));
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart != null ? weekStart : lastWeek);
        if (!start.equals(lastWeek)) {
            // NORMAL 只结算上一自然周：传更早的周是补偿/手动入口的职责，不能在这里越界
            throw exception(WEEK_START_INVALID);
        }
        List<Long> userIds = resolveSettleUserIds(start, TenantContextHolder.getTenantId());
        return settleUsers(start, userIds, ForayAttendanceSettlementSourceEnum.JOB.getSource(),
                ForayAttendanceSettleSceneEnum.NORMAL.getScene(), false);
    }

    @Override
    public ForayAttendanceSettleResultRespVO settleCompensation(int lookbackWeeks, int batchSize) {
        LocalDate today = LocalDate.now(ForayAttendanceCalculator.ZONE);
        LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(today);
        int weeks = Math.max(1, Math.min(lookbackWeeks, MAX_COMPENSATION_LOOKBACK_WEEKS));
        int limit = Math.max(1, batchSize);
        // 先收集回看窗口内「有考勤数据但尚无任何结算版本」的用户周，按周从新到旧，保证有界
        List<ForayAttendanceUserWeek> candidates = new ArrayList<>();
        for (int i = 0; i < weeks; i++) {
            LocalDate weekStart = lastWeek.minusWeeks(i);
            for (Long userId : resolveSettleUserIds(weekStart, TenantContextHolder.getTenantId())) {
                if (summaryMapper.selectLatestByUserIdAndWeekStart(userId, weekStart) == null) {
                    candidates.add(new ForayAttendanceUserWeek(userId, weekStart));
                }
            }
        }
        List<ForayAttendanceUserWeek> batch = candidates.size() > limit ? candidates.subList(0, limit) : candidates;
        int remaining = candidates.size() - batch.size();
        // 按周分组结算，日志按周留痕；每个用户周只补算一次、绝不重算已有版本
        Map<LocalDate, List<Long>> byWeek = new java.util.LinkedHashMap<>();
        for (ForayAttendanceUserWeek target : batch) {
            byWeek.computeIfAbsent(target.weekStartDate(), key -> new ArrayList<>()).add(target.userId());
        }
        ForayAttendanceSettleResultRespVO result = null;
        for (Map.Entry<LocalDate, List<Long>> entry : byWeek.entrySet()) {
            ForayAttendanceSettleResultRespVO weekResult = settleUsers(entry.getKey(), entry.getValue(),
                    ForayAttendanceSettlementSourceEnum.JOB.getSource(),
                    ForayAttendanceSettleSceneEnum.COMPENSATION.getScene(), false);
            if (result == null) {
                result = weekResult;
            } else {
                mergeResult(result, weekResult);
            }
        }
        if (result == null) {
            // 没有任何待补算用户周：仍写一条日志区分「跑了但没活」与「没跑」
            result = new ForayAttendanceSettleResultRespVO();
            LocalDateTime now = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
            result.setWeekStartDate(lastWeek);
            result.setTriggerSource(ForayAttendanceSettlementSourceEnum.JOB.getSource());
            result.setUserTotal(0);
            result.setCreatedVersions(0);
            result.setReusedVersions(0);
            result.setFailedUsers(0);
            result.setFailedUserIds(new ArrayList<>());
            result.setStartTime(now);
            result.setEndTime(now);
            result.setItems(new ArrayList<>());
            writeSettlementLog(lastWeek, ForayAttendanceSettlementSourceEnum.JOB.getSource(),
                    0, 0, 0, new ArrayList<>(), now, now);
        }
        result.setSettleScene(ForayAttendanceSettleSceneEnum.COMPENSATION.getScene());
        result.setRemaining(remaining);
        return result;
    }

    @Override
    public ForayAttendanceSettleResultRespVO recalculateSettledUserWeeks(Collection<ForayAttendanceUserWeek> targets) {
        if (CollUtil.isEmpty(targets)) {
            return emptyChangeRecalcResult();
        }
        // 只处理「已有结算版本」的用户周：未结算的周由读时/补偿入口负责，变更重算不得越界
        Map<LocalDate, List<Long>> byWeek = new java.util.LinkedHashMap<>();
        for (ForayAttendanceUserWeek target : targets) {
            if (target == null || target.userId() == null || target.weekStartDate() == null) {
                continue;
            }
            LocalDate weekStart = ForayAttendanceCalculator.weekStartOf(target.weekStartDate());
            if (summaryMapper.selectLatestByUserIdAndWeekStart(target.userId(), weekStart) == null) {
                continue;
            }
            byWeek.computeIfAbsent(weekStart, key -> new ArrayList<>()).add(target.userId());
        }
        if (byWeek.isEmpty()) {
            return emptyChangeRecalcResult();
        }
        ForayAttendanceSettleResultRespVO result = null;
        for (Map.Entry<LocalDate, List<Long>> entry : byWeek.entrySet()) {
            java.util.List<Long> distinctUsers = entry.getValue().stream().distinct().toList();
            ForayAttendanceSettleResultRespVO weekResult = settleUsers(entry.getKey(), distinctUsers,
                    ForayAttendanceSettlementSourceEnum.JOB.getSource(),
                    ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene(), false);
            if (result == null) {
                result = weekResult;
            } else {
                mergeResult(result, weekResult);
            }
        }
        result.setSettleScene(ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene());
        result.setRemaining(0);
        return result;
    }

    private ForayAttendanceSettleResultRespVO emptyChangeRecalcResult() {
        ForayAttendanceSettleResultRespVO result = new ForayAttendanceSettleResultRespVO();
        LocalDateTime now = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        result.setTriggerSource(ForayAttendanceSettlementSourceEnum.JOB.getSource());
        result.setUserTotal(0);
        result.setCreatedVersions(0);
        result.setReusedVersions(0);
        result.setFailedUsers(0);
        result.setFailedUserIds(new ArrayList<>());
        result.setItems(new ArrayList<>());
        result.setStartTime(now);
        result.setEndTime(now);
        result.setSettleScene(ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene());
        result.setRemaining(0);
        return result;
    }

    /** 补偿回看窗口硬上限：防止配置写大后变成全量历史扫描。 */
    static final int MAX_COMPENSATION_LOOKBACK_WEEKS = 52;

    /**
     * 结算一批用户同一周的公共实现。
     *
     * @param start       考勤周周一
     * @param userIds     用户列表
     * @param source      触发来源
     * @param fixedScene  固定场景（NORMAL/COMPENSATION/CHANGE_RECALC）；{@code null} 表示按手动规则逐用户判定
     * @param manualRule  是否手动入口（场景按「已有版本→3、早于上一周且无版本→2、其余→1」判定）
     */
    private ForayAttendanceSettleResultRespVO settleUsers(LocalDate start, List<Long> userIds, Integer source,
                                                         Integer fixedScene, boolean manualRule) {
        LocalDateTime startTime = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        int created = 0;
        int reused = 0;
        List<Long> failed = new ArrayList<>();
        List<ForayAttendanceSettleResultRespVO.Item> items = new ArrayList<>();
        for (Long userId : userIds) {
            try {
                ForayAttendanceWeeklySummaryDO before = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
                ForayAttendanceWeeklySummaryDO after = self.settleUserWeek(userId, start, source);
                boolean isReused = before != null && after != null && before.getId() != null
                        && before.getId().equals(after.getId());
                ForayAttendanceSettleResultRespVO.Item item = new ForayAttendanceSettleResultRespVO.Item(
                        userId, start, null, false, false, false);
                if (isReused) {
                    reused++;
                    item.setReused(true);
                } else {
                    created++;
                    item.setCreated(true);
                    item.setSettleScene(manualRule ? manualSceneOf(start, before) : fixedScene);
                }
                items.add(item);
            } catch (Exception ex) {
                // 单用户失败隔离：整批不能因为一个人（数据脏、规则缺失等）而全挂
                log.error("[settleUsers][用户({}) 周({}) 结算失败]", userId, start, ex);
                failed.add(userId);
                items.add(new ForayAttendanceSettleResultRespVO.Item(userId, start, null, false, false, true));
            }
        }
        LocalDateTime endTime = LocalDateTime.now(ForayAttendanceCalculator.ZONE);
        ForayAttendanceSettleResultRespVO result = new ForayAttendanceSettleResultRespVO();
        result.setWeekStartDate(start);
        result.setTriggerSource(source);
        result.setStartTime(startTime);
        result.setEndTime(endTime);
        result.setUserTotal(userIds.size());
        result.setCreatedVersions(created);
        result.setReusedVersions(reused);
        result.setFailedUsers(failed.size());
        result.setFailedUserIds(failed);
        result.setItems(items);
        result.setRemaining(0);
        result.setSettleScene(manualRule ? uniformSceneOf(items) : fixedScene);
        writeSettlementLog(start, source, userIds.size(), created, reused, failed, startTime, endTime);
        log.info("[settleUsers][周({}) 场景({}) 结算完成：人数 {}，新增版本 {}，复用 {}，失败 {}]",
                start, result.getSettleScene(), userIds.size(), created, reused, failed.size());
        return result;
    }

    /**
     * 手动入口场景规则（契约 §6.9）：已有版本且产生新版本 → 3 变更重算；
     * 无版本且目标周早于上一自然周 → 2 漏算补偿；其余 → 1 正常周结算；复用/失败无场景。
     */
    private static Integer manualSceneOf(LocalDate weekStart, ForayAttendanceWeeklySummaryDO before) {
        if (before != null) {
            return ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene();
        }
        LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(
                LocalDate.now(ForayAttendanceCalculator.ZONE));
        return weekStart.isBefore(lastWeek) ? ForayAttendanceSettleSceneEnum.COMPENSATION.getScene()
                : ForayAttendanceSettleSceneEnum.NORMAL.getScene();
    }

    private static Integer uniformSceneOf(List<ForayAttendanceSettleResultRespVO.Item> items) {
        Integer scene = null;
        for (ForayAttendanceSettleResultRespVO.Item item : items) {
            if (!Boolean.TRUE.equals(item.getCreated()) || item.getSettleScene() == null) {
                continue;
            }
            if (scene == null) {
                scene = item.getSettleScene();
            } else if (!scene.equals(item.getSettleScene())) {
                return null;
            }
        }
        return scene;
    }

    private static void mergeResult(ForayAttendanceSettleResultRespVO target, ForayAttendanceSettleResultRespVO add) {
        target.setUserTotal(nullSafe(target.getUserTotal()) + nullSafe(add.getUserTotal()));
        target.setCreatedVersions(nullSafe(target.getCreatedVersions()) + nullSafe(add.getCreatedVersions()));
        target.setReusedVersions(nullSafe(target.getReusedVersions()) + nullSafe(add.getReusedVersions()));
        target.setFailedUsers(nullSafe(target.getFailedUsers()) + nullSafe(add.getFailedUsers()));
        List<Long> failed = new ArrayList<>(target.getFailedUserIds() == null ? List.of() : target.getFailedUserIds());
        if (add.getFailedUserIds() != null) {
            failed.addAll(add.getFailedUserIds());
        }
        target.setFailedUserIds(failed);
        List<ForayAttendanceSettleResultRespVO.Item> items =
                new ArrayList<>(target.getItems() == null ? List.of() : target.getItems());
        if (add.getItems() != null) {
            items.addAll(add.getItems());
        }
        target.setItems(items);
        target.setEndTime(add.getEndTime());
        target.setStartTime(target.getStartTime() == null ? add.getStartTime() : target.getStartTime());
        target.setWeekStartDate(null);
    }

    private static int nullSafe(Integer value) {
        return value == null ? 0 : value;
    }

    private void writeSettlementLog(LocalDate start, Integer source, int userTotal, int created, int reused,
                                    List<Long> failed, LocalDateTime startTime, LocalDateTime endTime) {
        // 批次日志：即使一个人都没结算，也要留一行——「Job 跑了但没数据」和「Job 没跑」必须能区分
        ForayAttendanceSettlementLogDO logDO = ForayAttendanceSettlementLogDO.builder()
                .weekStartDate(start)
                .triggerSource(source)
                .userTotal(userTotal)
                .createdVersions(created)
                .reusedVersions(reused)
                .failedUserIds(CollUtil.isEmpty(failed) ? ""
                        : failed.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(""))
                .startTime(startTime)
                .endTime(endTime)
                .build();
        logDO.setCreateTime(endTime);
        settlementLogMapper.insert(logDO);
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
        List<ForayAttendanceSettleResultRespVO.Item> items = new ArrayList<>();
        try {
            // 「新增 or 复用」用调用前后最新版本 id 是否变化判断，与整租户结算同一口径
            ForayAttendanceWeeklySummaryDO before = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
            ForayAttendanceWeeklySummaryDO after = self.settleUserWeek(userId, start, source);
            boolean reused = before != null && before.getId() != null && before.getId().equals(after.getId());
            respVO.setCreatedVersions(reused ? 0 : 1);
            respVO.setReusedVersions(reused ? 1 : 0);
            ForayAttendanceSettleResultRespVO.Item item = new ForayAttendanceSettleResultRespVO.Item(
                    userId, start, null, !reused, reused, false);
            if (!reused) {
                // 手动入口：场景按 §6.9 的手动规则判定；复用不新建版本，场景为空
                Integer scene = manualSceneOf(start, before);
                item.setSettleScene(scene);
                respVO.setSettleScene(scene);
            }
            items.add(item);
        } catch (Exception ex) {
            // 与整租户结算一致：单用户失败也只记录，不把整次请求打成 500
            log.error("[settleSingleUser][周({}) 用户({}) 结算失败]", start, userId, ex);
            respVO.setFailedUsers(1);
            respVO.setFailedUserIds(new ArrayList<>(List.of(userId)));
            items.add(new ForayAttendanceSettleResultRespVO.Item(userId, start, null, false, false, true));
        }
        respVO.setItems(items);
        respVO.setRemaining(0);
        respVO.setEndTime(LocalDateTime.now(ForayAttendanceCalculator.ZONE));
        return respVO;
    }

    @Override
    public ForayAttendanceWeekRespVO getMyWeek(LocalDate weekStart) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        // 契约（Controller @Parameter）：weekStart 不传默认本周，这里按业务时区补齐，不能让 weekStartOf(null) 抛到 500
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart != null ? weekStart : LocalDate.now(ForayAttendanceCalculator.ZONE));
        Integer settleScene = null;
        try {
            // 契约（spec §4）：本人某周「实时结算」——先 settle 生成/复用快照再返回。
            // settle 是幂等的：指纹未变直接复用已有版本，所以刷新页面不会涨版本号。
            // 读时自动结算场景：无版本→1 正常周结算；已有版本且指纹变化→3 变更重算；复用无场景。
            ForayAttendanceWeeklySummaryDO before = summaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
            ForayAttendanceWeeklySummaryDO after = self.settleUserWeek(userId, start, ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
            if (after != null && (before == null || before.getId() == null || !before.getId().equals(after.getId()))) {
                settleScene = before == null ? ForayAttendanceSettleSceneEnum.NORMAL.getScene()
                        : ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene();
            }
        } catch (Exception ex) {
            // settle 失败（规则缺失、数据脏、并发冲突）时降级为下面的只读预览：看得到数字，
            // 但明确 settled=false。调用经 self 代理进入 settleUserWeek，其 @Transactional 生效，
            // summary 与逐日 7 行同一事务，异常时整体回滚，这里只是读取已提交的旧版本。
            log.warn("[getMyWeek][用户({}) 周({}) 实时结算失败，降级为只读预览]", userId, start, ex);
        }
        ForayAttendanceWeekRespVO view = buildWeekView(userId, start);
        view.setSettleScene(settleScene);
        return view;
    }

    @Override
    public PageResult<ForayAttendanceWeekRespVO> getWeekPage(ForayAttendanceWeekPageReqVO reqVO) {
        // 只返回每人每周的最新版本：条件已经下推成 SQL 子查询（见 Mapper.selectLatestVersionPage），
        // 因此 total 与实际返回的 list 语义一致，也不会每行再查一次（原实现是 N+1 且会出空页）
        //
        // 必须显式把 IPage 作为第一个参数传进去：MyBatis-Plus 的分页插件只认这个方法签名，
        // 少了它查询照跑但不分页、也不映射结果（返回 null），管理端页面会直接抛 NPE。
        //
        // M5：返回 VO 而不是 DO。SQL 已经保证「每人每周只有一行」（即最新版本），
        // 所以每一行都按最新版本处理（previewLatest=true）：没有逐日明细的行照旧给只读预览（settled=false），
        // 与 week/my 的降级口径一致
        IPage<ForayAttendanceWeeklySummaryDO> page = MyBatisUtils.buildPage(reqVO);
        summaryMapper.selectLatestVersionPage(page, reqVO);
        return new PageResult<>(buildWeekViews(page.getRecords().iterator(), true), page.getTotal());
    }

    @Override
    public List<ForayAttendanceWeekRespVO> getWeekVersions(Long userId, LocalDate weekStart) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        // M5：追溯接口返回的每个版本都是历史结论，必须各自带自己的逐日明细与请假。
        // 这里 previewLatest=false —— 历史版本不能被「现算预览」覆盖，否则追溯就失真；
        // 只取一次请假 + 一次明细（batch），不按版本逐条查
        List<ForayAttendanceWeeklySummaryDO> versions = summaryMapper.selectListByUserIdAndWeekStart(userId, start);
        return buildWeekViews(versions.iterator(), false);
    }

    @Override
    public PageResult<ForayAttendanceSettlementLogDO> getSettlementLogPage(ForayAttendanceSettlementLogPageReqVO reqVO) {
        return settlementLogMapper.selectPage(reqVO);
    }

    /**
     * 批量拼装周视图：{@code week/page}、{@code week/versions} 共用，把 {@link #buildWeekView} 里
     * 「逐行查库」的几处合并成固定条数：整批一次值日、一次请假、一次逐日明细，
     * 不再随行数增长（一页 10 行 × 3 条查询 = 30 条 SQL → 3 条）。
     *
     * <p>与 {@link #buildWeekView} 共用一个字段口径（见 {@link #fillSnapshotView}），区别只在取值方式。
     * {@code previewLatest} 决定「缺快照时是否现算预览」：
     * <ul>
     *   <li>{@code week/page}：SQL 只返回最新版本，所以每行都可以预览（与 week/my 的降级一致）；</li>
     *   <li>{@code week/versions}：历史版本绝不能现算，否则「为什么变了」的答案会被今天的打卡覆盖。</li>
     * </ul>
     *
     * @param summaryIterator 待拼装的行，迭代顺序即返回顺序
     * @param previewLatest   没有逐日明细（= 没有快照）时是否现算预览
     */
    private List<ForayAttendanceWeekRespVO> buildWeekViews(Iterator<ForayAttendanceWeeklySummaryDO> summaryIterator,
                                                           boolean previewLatest) {
        List<ForayAttendanceWeeklySummaryDO> summaries = new ArrayList<>();
        summaryIterator.forEachRemaining(summaries::add);
        if (summaries.isEmpty()) {
            return new ArrayList<>();
        }
        // 值日与周无关（取「今天」的名单），整批只查一次
        List<Long> dutyUserIds = dutyService.getDutyUserIdsOfDay(LocalDate.now(ForayAttendanceCalculator.ZONE));
        List<Long> userIds = summaries.stream().map(ForayAttendanceWeeklySummaryDO::getUserId).distinct().toList();
        List<Long> summaryIds = summaries.stream().map(ForayAttendanceWeeklySummaryDO::getId)
                .filter(Objects::nonNull).distinct().toList();

        // 1. 逐日明细：一次 IN 查回本页全部版本，按版本编号分桶。查不到行 = 该周一版（未结算）
        Map<Long, List<ForayAttendanceDayRowDO>> dayRowsBySummaryId = new HashMap<>();
        if (!summaryIds.isEmpty()) {
            for (ForayAttendanceDayRowDO dayRow : dayRowMapper.selectListBySummaryIds(summaryIds)) {
                dayRowsBySummaryId.computeIfAbsent(dayRow.getSummaryId(), key -> new ArrayList<>()).add(dayRow);
            }
        }

        // 2. 请假：一次 IN 查回本页「所有周合成的区间」，再按「用户|周」在内存分桶
        Map<String, List<LocalDate>> leaveDatesByUserWeek = new HashMap<>();
        LocalDate rangeStart = LocalDate.MAX;
        LocalDate rangeEnd = LocalDate.MIN;
        for (ForayAttendanceWeeklySummaryDO summary : summaries) {
            LocalDate start = ForayAttendanceCalculator.weekStartOf(summary.getWeekStartDate());
            rangeStart = start.isBefore(rangeStart) ? start : rangeStart;
            LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
            rangeEnd = end.isAfter(rangeEnd) ? end : rangeEnd;
        }
        for (ForayAttendanceLeaveDO leave : leaveMapper.selectListByUserIdsAndDateRange(userIds, rangeStart, rangeEnd)) {
            if (leave.getLeaveDate() == null) {
                continue;
            }
            LocalDate leaveWeekStart = ForayAttendanceCalculator.weekStartOf(leave.getLeaveDate());
            leaveDatesByUserWeek.computeIfAbsent(userWeekKey(leave.getUserId(), leaveWeekStart), key -> new ArrayList<>())
                    .add(leave.getLeaveDate());
        }

        List<ForayAttendanceWeekRespVO> result = new ArrayList<>(summaries.size());
        for (ForayAttendanceWeeklySummaryDO summary : summaries) {
            LocalDate start = ForayAttendanceCalculator.weekStartOf(summary.getWeekStartDate());
            List<ForayAttendanceDayRowDO> dayRows = dayRowsBySummaryId.getOrDefault(summary.getId(), List.of());
            if (previewLatest && dayRows.isEmpty()) {
                // 与 buildWeekView 的「未结算 → 只读预览」分支一致：settled=false，数字现算且不落库
                ForayAttendanceWeekRespVO preview = ForayAttendanceConvertSupport.preview(summary.getUserId(), start,
                        punchMapper, leaveMapper, ruleService);
                preview.setDutyUserIds(dutyUserIds);
                result.add(preview);
                continue;
            }
            result.add(fillSnapshotView(summary, leaveDatesOf(leaveDatesByUserWeek, summary.getUserId(), start),
                    dayRows, dutyUserIds, resp -> resp.setSummaryId(summary.getId())));
        }
        return result;
    }

    /**
     * 取某用户某周（周一…周日）在内存分桶里的请假日期并排序——与
     * {@code leaveMapper.selectListByUserIdAndDateRange(userId, start, start + 6)} 同口径同顺序。
     */
    private static List<LocalDate> leaveDatesOf(Map<String, List<LocalDate>> leaveDatesByUserWeek,
                                                Long userId, LocalDate weekStart) {
        List<LocalDate> dates = leaveDatesByUserWeek.getOrDefault(userWeekKey(userId, weekStart), new ArrayList<>());
        dates.sort(LocalDate::compareTo);
        return dates;
    }

    /**
     * 快照 → 周视图的统一口径：{@link #buildWeekView}…/{@link #buildWeekViews} 都走这里，
     * 防止两条路径的 settled / requiredHours / settledAt 语义漂移。
     *
     * @param summaryIdSetter 回填版本号的写法，由调用方决定（批量路径里它是循环变量）
     */
    private static ForayAttendanceWeekRespVO fillSnapshotView(ForayAttendanceWeeklySummaryDO summary,
                                                              List<LocalDate> leaveDates,
                                                              List<ForayAttendanceDayRowDO> dayRows,
                                                              List<Long> dutyUserIds,
                                                              Consumer<ForayAttendanceWeekRespVO> summaryIdSetter) {
        ForayAttendanceWeekRespVO respVO = BeanUtils.toBean(summary, ForayAttendanceWeekRespVO.class);
        summaryIdSetter.accept(respVO);
        respVO.setSettled(true);
        // 结算时间 = 快照自身的创建时间（结算即落库，一行一个版本）；版本视图里每行各用各的
        respVO.setSettledAt(summary.getCreateTime());
        respVO.setRequiredHours(ForayAttendanceCalculator.minutesToHours(
                summary.getRequiredMinutesPerWeek() == null
                        ? ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES
                        : summary.getRequiredMinutesPerWeek()));
        applyMinutesCalibers(respVO, effectiveMinutesOf(summary), targetMinutesOf(summary));
        // 阈值分级新增字段（契约 §3）：档位原值与折后天数并列给出，
        // 前端才能解释「为什么本周要求是 24 小时而不是 30 小时」
        respVO.setBaseRequiredMinutes(baseMinutesOf(summary));
        // P1-2：口径文案由标识推导，批量路径（week/page、week/versions）同样要成对给出，
        // 否则单个周视图有文案、版本列表没有——同一字段两个口径，前端只能二选一地信
        respVO.setCaliberDesc(ForayAttendanceCaliber.descOf(summary.getCaliber()));
        respVO.setLeaveWorkdays(leaveWorkdaysOf(leaveDates, summary.getWeekStartDate()));
        respVO.setLeaveDates(leaveDates);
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
        respVO.setDutyUserIds(dutyUserIds);
        return respVO;
    }

    /**
     * OA-11b：实际分钟数。优先取快照的 {@code workedMinutes}；加列前只落了 {@code workedHours} 的历史行按分钟换算
     * （四舍五入），不能因为缺列就显示成 0。
     */
    static int effectiveMinutesOf(ForayAttendanceWeeklySummaryDO summary) {
        if (summary.getWorkedMinutes() != null) {
            return summary.getWorkedMinutes();
        }
        if (summary.getWorkedHours() != null) {
            return summary.getWorkedHours().multiply(BigDecimal.valueOf(60))
                    .setScale(0, java.math.RoundingMode.HALF_UP).intValue();
        }
        return 0;
    }

    /**
     * OA-11b：目标分钟数 = 折算后的周要求（请假只折减目标，不增加有效工时）。旧快照缺列时回落到默认阈值。
     */
    static int targetMinutesOf(ForayAttendanceWeeklySummaryDO summary) {
        return summary.getRequiredMinutesPerWeek() != null
                ? summary.getRequiredMinutesPerWeek() : ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES;
    }

    /**
     * OA-11b 三口径统一回填：缺口 = max(目标 − 有效, 0)，达标 = 有效 ≥ 目标。
     * 预览、快照、版本快照三条路径都走这里，避免同名字段在不同接口口径漂移。
     */
    static void applyMinutesCalibers(ForayAttendanceWeekRespVO respVO, int effectiveMinutes, int targetMinutes) {
        respVO.setActualMinutes(effectiveMinutes);
        respVO.setEffectiveMinutes(effectiveMinutes);
        respVO.setTargetMinutes(targetMinutes);
        respVO.setGapMinutes(Math.max(targetMinutes - effectiveMinutes, 0));
        respVO.setQualified(effectiveMinutes >= targetMinutes);
    }

    private static String userWeekKey(Long userId, LocalDate weekStart) {
        return userId + "|" + weekStart;
    }

    /**
     * 拼装某用户某周的视图：最新结算快照 + 逐日明细 + 请假日期 + 值日。
     *
     * <p>没结算过的周也要能看：此时 {@code settled = false}，明细从打卡现算一遍供预览，
     * 但<b>不落库</b>——预览的数字不算结论，避免「看了一眼就有了结论」的错觉。
     */
    @Override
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
            applyMinutesCalibers(respVO, effectiveMinutesOf(summary), targetMinutesOf(summary));
            // 旧版本没有 base 列 → 回落 requiredMinutesPerWeek（见 baseMinutesOf）
            respVO.setBaseRequiredMinutes(baseMinutesOf(summary));
            // 档位三件套（契约 §3）：快照里存的是「当时按哪条规则/哪一环结算的」，必须原样回填。
            // 不能用 resolveForUser 现算——那会把今天改过的档位套到历史快照上，
            // 用户就会看到「上周明明按 25 小时结算，界面却写 30 小时」。
            // P0-1 / P1-3：matchedBy / grade 已随结算落进快照，这里<b>不再反查规则</b>：
            //   - 反查只能回答「这条规则现在适用于谁 / 现在叫什么档」，答不了「那周为什么命中这档」；
            //   - 规则被改名/删除时反查会把历史显示跟着改掉，还会把「未记录」伪装成「默认档」。
            // 快照里为 NULL（加列之前结出来的历史行）就如实返回 null，由前端显示「未记录」。
            respVO.setRuleId(summary.getRuleId());
            respVO.setMatchedBy(summary.getMatchedBy());
            respVO.setGrade(summary.getGrade());
            // P1-2：口径标识及其文案成对出现；历史行未记录口径时两个都返回 null
            respVO.setCaliber(summary.getCaliber());
            respVO.setCaliberDesc(ForayAttendanceCaliber.descOf(summary.getCaliber()));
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
        respVO.setLeaveWorkdays(leaveWorkdaysOf(leaveDates, start));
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

    // ==================== 阈值折算（结算与预览共用同一口径） ====================

    /**
     * 工作日数：每周按 {@code 5} 天工作制折算。
     *
     * <p>写成常量而不是从日历/节假日表推：本系统的考勤口径就是「周一到周五上班」，
     * 节假日目前不参与阈值计算，引入一张假期表会让阈值随时间悄悄变化而无法复现。
     */
    static final int WORK_DAYS_PER_WEEK = 5;

    /**
     * 请假折算后的有效阈值：{@code round(base × (5 − leaveWorkdays) / 5)}。
     *
     * <p>折算的必要性：档位给的是「满勤一周要干 1800 分钟」。一个人周三请了假，
     * 只来四天却要被判「没达标」，这是把请假又变成了缺勤。按工作日比例扣掉才是常识口径。
     *
     * <p>三条边界：
     * <ul>
     *   <li>只数<b>周一至周五</b>的请假；周末请假不影响阈值（本来就不上班，扣了等于白送一天）。</li>
     *   <li>上限 5：同一工作日重复请假（半天两条、跨天调休重叠）只算一天，扣到 0 为止不为负。</li>
     *   <li>整周工作日全请假 → 阈值 0。此时 Calculator 的 {@code onLeave} 短路已经判为达标，
     *       阈值 0 只是为了不让 {@code required_minutes_per_week = 0} 这种非法值进库。</li>
     * </ul>
     *
     * <p>取 {@code RoundingMode.HALF_UP}：1800 × 4/5 = 1440 整除；1700 × 4/5 = 1360 整除；
     * 只在除不尽（如 1810 × 3/5 = 1086）时才需要定方向，向上取整对员工更友好，
     * 且与「{@code >=} 达标」一起读才自洽：阈值向上取整 + 达到即达标 = 不因取整把人判成缺勤。
     *
     * @param baseMinutes   档位原值（未折算）
     * @param leaveDates    本周请假日期（可含周末、可重复）
     * @param weekStartDate 考勤周周一
     */
    public static int effectiveMinutesOf(int baseMinutes, Collection<LocalDate> leaveDates, LocalDate weekStartDate) {
        if (baseMinutes <= 0) {
            return baseMinutes;
        }
        int leaveWorkdays = leaveWorkdaysOf(leaveDates, weekStartDate);
        if (leaveWorkdays <= 0) {
            return baseMinutes;
        }
        int effective = (int) Math.round((double) baseMinutes * (WORK_DAYS_PER_WEEK - leaveWorkdays)
                / WORK_DAYS_PER_WEEK);
        return effective < 0 ? 0 : effective;
    }

    /**
     * 本周落在周一至周五的请假日期数（上限 {@link #WORK_DAYS_PER_WEEK}）。
     *
     * <p>按「星期几」判而不是按「与周一相差几天」判：差 5/6 就是周六周日，同理等价，
     * 但直接比 {@link DayOfWeek} 让「周末不计」这条规则在代码里一眼可见。
     */
    public static int leaveWorkdaysOf(Collection<LocalDate> leaveDates, LocalDate weekStartDate) {
        if (leaveDates == null || leaveDates.isEmpty()) {
            return 0;
        }
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStartDate);
        Set<LocalDate> workdays = new HashSet<>();
        for (LocalDate date : leaveDates) {
            if (date == null || !ForayAttendanceCalculator.weekStartOf(date).equals(start)) {
                continue;
            }
            DayOfWeek dayOfWeek = date.getDayOfWeek();
            if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
                continue;
            }
            workdays.add(date);
            if (workdays.size() >= WORK_DAYS_PER_WEEK) {
                break;
            }
        }
        return workdays.size();
    }

    /**
     * 读侧的档位原值：新数据直接读 {@code base_required_minutes_per_week}，
     * 旧数据（该列为 NULL）回落到 {@code required_minutes_per_week}。
     *
     * <p>回落的正当性：加列之前没有档位概念，那一行的 {@code required_minutes_per_week} 就是档位原值
     * （当时还没引入请假折算）。回落到它至少能给出一个「当时用了多少分钟」的真实答案，
     * 比返回 0 或 NULL 强得多。
     */
    public static Integer baseMinutesOf(ForayAttendanceWeeklySummaryDO summary) {
        if (summary == null) {
            return null;
        }
        return summary.getBaseRequiredMinutesPerWeek() != null
                ? summary.getBaseRequiredMinutesPerWeek()
                : summary.getRequiredMinutesPerWeek();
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