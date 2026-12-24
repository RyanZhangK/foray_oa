package cn.iocoder.yudao.module.foray.attendance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceDayRowDO;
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
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSessionLoader;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekService;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * R2 回归：批量/单用户入口内部调用 {@code settleUserWeek} 必须经过 Spring 事务代理。
 *
 * <p>用真实 Spring 上下文 + 事务拦截器 + 可观测的 {@link PlatformTransactionManager} 验证：
 * summary 与逐日 7 行在同一个事务内，逐日写入中途失败时该用户事务回滚、其余用户不受影响。
 * 不连库：事务管理器是 mock，只记录 getTransaction/commit/rollback。
 */
class ForayAttendanceWeekTransactionTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);
    private static final Long FAIL_USER = 2L;

    @Configuration
    @EnableTransactionManagement
    static class TxConfig {
    }

    private record Fixture(AnnotationConfigApplicationContext context, ForayAttendanceWeekService service,
                           PlatformTransactionManager txManager, ForayAttendanceDayRowMapper dayRowMapper,
                           ForayAttendanceWeeklySummaryMapper summaryMapper) {
    }

    private Fixture context() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());

        ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
        when(punchMapper.selectDistinctUserIdsByTimeRange(any(), any())).thenReturn(List.of(1L, FAIL_USER, 3L));
        when(punchMapper.selectListByUserIdAndTimeRange(anyLong(), any(), any())).thenReturn(List.of());

        ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of());
        when(leaveMapper.selectDistinctUserIdsByDateRange(any(), any())).thenReturn(List.of());

        ForayAttendanceWeeklySummaryMapper summaryMapper = mock(ForayAttendanceWeeklySummaryMapper.class);
        when(summaryMapper.selectByFingerprint(anyLong(), any(), anyLong(), any(), anyInt(), any())).thenReturn(null);
        when(summaryMapper.selectListByUserIdAndWeekStart(anyLong(), any())).thenReturn(List.of());
        when(summaryMapper.selectLatestByUserIdAndWeekStart(anyLong(), any())).thenReturn(null);
        AtomicLong ids = new AtomicLong(7000);
        when(summaryMapper.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(ids.incrementAndGet());
            return 1;
        });

        ForayAttendanceDayRowMapper dayRowMapper = mock(ForayAttendanceDayRowMapper.class);
        when(dayRowMapper.insert(any(ForayAttendanceDayRowDO.class))).thenAnswer(invocation -> {
            ForayAttendanceDayRowDO row = invocation.getArgument(0);
            // 模拟 summary 已插入后、逐日明细写到一半失败：只有同一事务回滚才不会留下缺行快照
            if (FAIL_USER.equals(row.getUserId())) {
                throw new IllegalStateException("day row insert failed");
            }
            row.setId(ids.incrementAndGet());
            return 1;
        });

        ForayAttendanceSettlementLogMapper settlementLogMapper = mock(ForayAttendanceSettlementLogMapper.class);
        when(settlementLogMapper.insert(any(ForayAttendanceSettlementLogDO.class))).thenReturn(1);

        ForayAttendanceRuleService ruleService = mock(ForayAttendanceRuleService.class);
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 1L, "default", "ALL"));
        ForayAttendanceDutyService dutyService = mock(ForayAttendanceDutyService.class);

        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean("txManager", PlatformTransactionManager.class, () -> txManager);
        ctx.registerBean(ForayAttendancePunchMapper.class, () -> punchMapper);
        ctx.registerBean(ForayAttendanceLeaveMapper.class, () -> leaveMapper);
        ctx.registerBean(ForayAttendanceWeeklySummaryMapper.class, () -> summaryMapper);
        ctx.registerBean(ForayAttendanceDayRowMapper.class, () -> dayRowMapper);
        ctx.registerBean(ForayAttendanceSettlementLogMapper.class, () -> settlementLogMapper);
        ctx.registerBean(ForayAttendanceRuleService.class, () -> ruleService);
        ctx.registerBean(ForayAttendanceDutyService.class, () -> dutyService);
        ForayAttendanceSessionLoader sessionLoader = new ForayAttendanceSessionLoader();
        ReflectionTestUtils.setField(sessionLoader, "punchMapper", punchMapper);
        ctx.registerBean(ForayAttendanceSessionLoader.class, () -> sessionLoader);
        ctx.registerBean("txConfig", TxConfig.class);
        ctx.register(ForayAttendanceWeekServiceImpl.class);
        ctx.refresh();
        return new Fixture(ctx, ctx.getBean(ForayAttendanceWeekService.class), txManager, dayRowMapper, summaryMapper);
    }

    @Test
    @DisplayName("R2：批量入口内部调用走事务代理；单用户逐日行失败只回滚该用户，其余提交")
    void batchSettleRunsEachUserInOwnTransactionAndIsolatesFailure() {
        Fixture f = context();
        try {
            ForayAttendanceSettleResultRespVO result = f.service()
                    .settleWeek(MONDAY, ForayAttendanceSettlementSourceEnum.JOB.getSource());

            assertEquals(3, result.getUserTotal());
            assertEquals(2, result.getCreatedVersions());
            assertEquals(1, result.getFailedUsers());
            assertTrue(result.getFailedUserIds().contains(FAIL_USER));
            // 每个用户各开启一次事务：失败用户 rollback，其余两个 commit
            verify(f.txManager(), times(3)).getTransaction(any(TransactionDefinition.class));
            verify(f.txManager(), times(2)).commit(any(TransactionStatus.class));
            verify(f.txManager(), times(1)).rollback(any(TransactionStatus.class));
            // 失败用户在写入逐日明细时抛异常（summary 插入已发生，靠事务回滚保证不落库）
            verify(f.summaryMapper(), times(3)).insert(any(ForayAttendanceWeeklySummaryDO.class));
            verify(f.dayRowMapper(), times(1 + 7 + 7)).insert(any(ForayAttendanceDayRowDO.class));
        } finally {
            f.context().close();
        }
    }

    @Test
    @DisplayName("R2：单用户入口内部调用走事务代理，异常时事务回滚")
    void singleUserSettleRunsInTransaction() {
        Fixture f = context();
        try {
            ForayAttendanceSettleResultRespVO result = f.service()
                    .settleSingleUser(FAIL_USER, MONDAY, ForayAttendanceSettlementSourceEnum.MANUAL.getSource());

            assertEquals(1, result.getUserTotal());
            assertEquals(1, result.getFailedUsers());
            assertEquals(0, result.getCreatedVersions());
            verify(f.txManager(), times(1)).getTransaction(any(TransactionDefinition.class));
            verify(f.txManager(), times(1)).rollback(any(TransactionStatus.class));
            verify(f.txManager(), times(0)).commit(any(TransactionStatus.class));
        } finally {
            f.context().close();
        }
    }
}
