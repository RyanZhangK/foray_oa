package cn.iocoder.yudao.module.foray.attendance.service.week;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import cn.iocoder.yudao.module.foray.attendance.framework.config.ForayAttendanceSettleProperties;

/**
 * 变更重算（CHANGE_RECALC）的默认实现。
 *
 * <p>重算在事务提交后执行：主业务已落库（打卡/请假/规则可见），即使重算异常也只记日志，
 * 不影响用户已经成功的打卡/请假操作；失败的用户周仍可由读时自动结算或漏算补偿兜底。
 */
@Service
@Slf4j
public class ForayAttendanceChangeRecalcServiceImpl implements ForayAttendanceChangeRecalcService {

    @Resource
    private ForayAttendanceWeekService weekService;

    @Resource
    private ForayAttendanceWeeklySummaryMapper summaryMapper;

    @Resource
    private ForayAttendanceSettleProperties settleProperties;

    @Override
    public void recalcForUserWeeks(Long userId, java.util.Collection<LocalDate> weekStarts) {
        if (userId == null || weekStarts == null || weekStarts.isEmpty()) {
            return;
        }
        List<ForayAttendanceUserWeek> targets = new ArrayList<>();
        Set<LocalDate> seen = new LinkedHashSet<>();
        for (LocalDate weekStart : weekStarts) {
            if (weekStart == null) {
                continue;
            }
            LocalDate normalized = ForayAttendanceCalculator.weekStartOf(weekStart);
            if (seen.add(normalized)) {
                targets.add(new ForayAttendanceUserWeek(userId, normalized));
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        afterCommit("用户周变更重算", () -> weekService.recalculateSettledUserWeeks(targets));
    }

    @Override
    public void recalcForRuleChange() {
        afterCommit("规则变更重算", () -> {
            LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(
                    LocalDate.now(ForayAttendanceCalculator.ZONE));
            int weeks = Math.max(1, Math.min(settleProperties.getCompensationLookbackWeeks(),
                    ForayAttendanceWeekServiceImpl.MAX_COMPENSATION_LOOKBACK_WEEKS));
            LocalDate from = lastWeek.minusWeeks(weeks - 1L);
            List<ForayAttendanceWeeklySummaryDO> settled = summaryMapper.selectSettledUserWeeks(from, lastWeek);
            if (settled == null || settled.isEmpty()) {
                return;
            }
            int batchSize = Math.max(1, settleProperties.getCompensationBatchSize());
            // 规则变更影响面可能很大：按批次有界重算，避免一次请求长时间占用线程
            for (int i = 0; i < settled.size(); i += batchSize) {
                List<ForayAttendanceUserWeek> batch = new ArrayList<>();
                for (ForayAttendanceWeeklySummaryDO summary : settled.subList(i, Math.min(i + batchSize, settled.size()))) {
                    batch.add(new ForayAttendanceUserWeek(summary.getUserId(), summary.getWeekStartDate()));
                }
                weekService.recalculateSettledUserWeeks(batch);
            }
        });
    }

    /**
     * 事务提交后再执行；没有活动事务同步时立即执行。重算失败只记日志，绝不回滚主业务。
     */
    private void afterCommit(String scene, Runnable action) {
        Runnable guarded = () -> {
            long begin = System.currentTimeMillis();
            try {
                action.run();
                log.info("[changeRecalc][{} 完成，耗时 {}ms]", scene, System.currentTimeMillis() - begin);
            } catch (Exception ex) {
                log.error("[changeRecalc][{} 失败，已保留读时自动结算/漏算补偿兜底]", scene, ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    guarded.run();
                }
            });
        } else {
            guarded.run();
        }
    }

}
