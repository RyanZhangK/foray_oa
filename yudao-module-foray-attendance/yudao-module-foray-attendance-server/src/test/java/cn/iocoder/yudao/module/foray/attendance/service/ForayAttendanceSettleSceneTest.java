package cn.iocoder.yudao.module.foray.attendance.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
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
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleResolution;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettleSceneEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceUserWeek;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSessionLoader;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * OA-14 / D6：结算拆分三类入口与场景映射。
 *
 * <p>覆盖：NORMAL 只结算上一自然周整租户；COMPENSATION 只补无结算版本、有界批次并报告剩余；
 * CHANGE_RECALC 只重算已有版本且指纹变化的用户周；手动/读时场景按 §6.9 规则。
 */
class ForayAttendanceSettleSceneTest {

    private static final LocalDate LAST_WEEK = ForayAttendanceCalculator.lastWeekStart(
            LocalDate.now(ForayAttendanceCalculator.ZONE));

    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private final ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);
    private final ForayAttendanceWeeklySummaryMapper summaryMapper = mock(ForayAttendanceWeeklySummaryMapper.class);
    private final ForayAttendanceDayRowMapper dayRowMapper = mock(ForayAttendanceDayRowMapper.class);
    private final ForayAttendanceSettlementLogMapper settlementLogMapper =
            mock(ForayAttendanceSettlementLogMapper.class);
    private final ForayAttendanceRuleService ruleService = mock(ForayAttendanceRuleService.class);
    private final ForayAttendanceDutyService dutyService = mock(ForayAttendanceDutyService.class);

    private ForayAttendanceWeekServiceImpl weekService;

    @BeforeEach
    void setUp() {
        weekService = new ForayAttendanceWeekServiceImpl();
        ReflectionTestUtils.setField(weekService, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(weekService, "leaveMapper", leaveMapper);
        ReflectionTestUtils.setField(weekService, "summaryMapper", summaryMapper);
        ReflectionTestUtils.setField(weekService, "dayRowMapper", dayRowMapper);
        ReflectionTestUtils.setField(weekService, "settlementLogMapper", settlementLogMapper);
        ReflectionTestUtils.setField(weekService, "ruleService", ruleService);
        ReflectionTestUtils.setField(weekService, "dutyService", dutyService);
        // R2：生产环境 self 是 Spring 事务代理；纯 Mockito 单测无代理，指向自身以保持语义
        ReflectionTestUtils.setField(weekService, "self", weekService);
        // t8：结算/预览改走统一会话加载器；用真实组件 + 同一 punchMapper mock，保持既有桩语义
        ForayAttendanceSessionLoader sessionLoader = new ForayAttendanceSessionLoader();
        ReflectionTestUtils.setField(sessionLoader, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(weekService, "sessionLoader", sessionLoader);
        when(ruleService.resolveForUser(anyLong()))
                .thenReturn(new ForayAttendanceRuleResolution(1800, 1L, "default", "ALL"));
        AtomicLong ids = new AtomicLong(5000);
        when(summaryMapper.insert(any(ForayAttendanceWeeklySummaryDO.class))).thenAnswer(invocation -> {
            ForayAttendanceWeeklySummaryDO record = invocation.getArgument(0);
            record.setId(ids.incrementAndGet());
            return 1;
        });
        when(dayRowMapper.insert(any(ForayAttendanceDayRowDO.class))).thenReturn(1);
        when(settlementLogMapper.insert(any(ForayAttendanceSettlementLogDO.class))).thenReturn(1);
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of());
        when(summaryMapper.selectListByUserIdAndWeekStart(anyLong(), any())).thenReturn(List.of());
        when(summaryMapper.selectByFingerprint(anyLong(), any(), anyLong(), any(), anyInt(), any())).thenReturn(null);
    }

    @Test
    @DisplayName("NORMAL：只允许上一自然周，整租户结算；场景固定为 1")
    void normalSettleOnlyLastWeekWholeTenant() {
        assertThrows(ServiceException.class, () -> weekService.settleNormalWeek(LAST_WEEK.minusWeeks(1)),
                "NORMAL 不得结算更早的周（那是 COMPENSATION/手动的职责）");
        assertThrows(ServiceException.class, () -> weekService.settleNormalWeek(LAST_WEEK.plusWeeks(1)),
                "NORMAL 不得结算本周/未来周");

        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(LAST_WEEK)),
                eq(ForayAttendanceCalculator.weekEndExclusive(LAST_WEEK)))).thenReturn(List.of(1L, 2L));
        when(leaveMapper.selectDistinctUserIdsByDateRange(eq(LAST_WEEK), any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRange(eq(1L), any(), any())).thenReturn(thirtyHours(1L, LAST_WEEK));
        when(punchMapper.selectListByUserIdAndTimeRange(eq(2L), any(), any())).thenReturn(thirtyHours(2L, LAST_WEEK));

        ForayAttendanceSettleResultRespVO result = weekService.settleNormalWeek(LAST_WEEK);

        assertEquals(ForayAttendanceSettleSceneEnum.NORMAL.getScene(), result.getSettleScene());
        assertEquals(2, result.getUserTotal());
        assertEquals(2, result.getCreatedVersions());
        assertEquals(0, result.getFailedUsers());
        assertEquals(2, result.getItems().size());
        assertTrue(result.getItems().stream().allMatch(item ->
                Boolean.TRUE.equals(item.getCreated())
                        && ForayAttendanceSettleSceneEnum.NORMAL.getScene().equals(item.getSettleScene())));
        assertEquals(0, result.getRemaining());
    }

    @Test
    @DisplayName("COMPENSATION：只补无结算版本的用户周，场景 2；已有版本的不重算")
    void compensationOnlyUnsettledWeeks() {
        LocalDate olderWeek = LAST_WEEK.minusWeeks(1);
        // 上一周有用户 1（已有版本，不应重算），更早一周有用户 2（无版本，应补算）
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(LAST_WEEK)),
                eq(ForayAttendanceCalculator.weekEndExclusive(LAST_WEEK)))).thenReturn(List.of(1L));
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(olderWeek)),
                eq(ForayAttendanceCalculator.weekEndExclusive(olderWeek)))).thenReturn(List.of(2L));
        when(leaveMapper.selectDistinctUserIdsByDateRange(eq(LAST_WEEK), any())).thenReturn(List.of());
        when(leaveMapper.selectDistinctUserIdsByDateRange(eq(olderWeek), any())).thenReturn(List.of());
        ForayAttendanceWeeklySummaryDO existing = ForayAttendanceWeeklySummaryDO.builder()
                .id(700L).userId(1L).weekStartDate(LAST_WEEK).calculationVersion(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(1L, LAST_WEEK)).thenReturn(existing);
        when(summaryMapper.selectLatestByUserIdAndWeekStart(2L, olderWeek)).thenReturn(null);
        when(punchMapper.selectListByUserIdAndTimeRange(eq(2L), any(), any())).thenReturn(thirtyHours(2L, olderWeek));

        ForayAttendanceSettleResultRespVO result = weekService.settleCompensation(2, 10);

        assertEquals(ForayAttendanceSettleSceneEnum.COMPENSATION.getScene(), result.getSettleScene());
        assertEquals(0, result.getRemaining());
        assertEquals(1, result.getUserTotal());
        assertEquals(1, result.getCreatedVersions());
        assertEquals(1, result.getItems().size());
        ForayAttendanceSettleResultRespVO.Item item = result.getItems().get(0);
        assertEquals(2L, item.getUserId());
        assertEquals(olderWeek, item.getWeekStartDate());
        assertEquals(ForayAttendanceSettleSceneEnum.COMPENSATION.getScene(), item.getSettleScene());
        verify(summaryMapper, times(1)).selectLatestByUserIdAndWeekStart(1L, LAST_WEEK);
        verify(summaryMapper, never()).selectByFingerprint(eq(1L), any(), anyLong(), any(), anyInt(), any());
        // 周 1 已有版本不产生任何结算调用；周 2 补算写 1 条
        verify(dayRowMapper, times(7)).insert(any(ForayAttendanceDayRowDO.class));
    }

    @Test
    @DisplayName("COMPENSATION：批次有界，超出部分记入 remaining，下一轮继续")
    void compensationBatchIsBounded() {
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(LAST_WEEK)),
                eq(ForayAttendanceCalculator.weekEndExclusive(LAST_WEEK)))).thenReturn(List.of(1L, 2L));
        when(leaveMapper.selectDistinctUserIdsByDateRange(any(), any())).thenReturn(List.of());
        when(summaryMapper.selectLatestByUserIdAndWeekStart(anyLong(), any())).thenReturn(null);
        when(punchMapper.selectListByUserIdAndTimeRange(anyLong(), any(), any())).thenReturn(thirtyHours(1L, LAST_WEEK));

        ForayAttendanceSettleResultRespVO result = weekService.settleCompensation(1, 1);

        assertEquals(1, result.getUserTotal());
        assertEquals(1, result.getRemaining(), "2 个候选只处理 1 个，剩 1 个留给下一轮");
        assertEquals(1, result.getItems().size());
    }

    @Test
    @DisplayName("CHANGE_RECALC：只重算已有版本的用户周，指纹变化才产出场景 3 的新版本；未结算周跳过")
    void changeRecalcOnlySettledUserWeeks() {
        when(summaryMapper.selectLatestByUserIdAndWeekStart(1L, LAST_WEEK)).thenReturn(
                ForayAttendanceWeeklySummaryDO.builder().id(700L).userId(1L).weekStartDate(LAST_WEEK)
                        .calculationVersion(1).build());
        when(summaryMapper.selectLatestByUserIdAndWeekStart(2L, LAST_WEEK)).thenReturn(null);
        when(punchMapper.selectListByUserIdAndTimeRange(eq(1L), any(), any())).thenReturn(thirtyHours(1L, LAST_WEEK));

        ForayAttendanceSettleResultRespVO result = weekService.recalculateSettledUserWeeks(
                List.of(new ForayAttendanceUserWeek(1L, LAST_WEEK), new ForayAttendanceUserWeek(2L, LAST_WEEK)));

        assertEquals(ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene(), result.getSettleScene());
        assertEquals(1, result.getUserTotal(), "未结算的用户周不参与变更重算");
        assertEquals(1, result.getCreatedVersions(), "已有版本且指纹不同 -> 追加新版本");
        assertEquals(1, result.getItems().size());
        assertEquals(ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene(),
                result.getItems().get(0).getSettleScene());
        verify(summaryMapper, never()).selectByFingerprint(eq(2L), any(), anyLong(), any(), anyInt(), any());
    }

    @Test
    @DisplayName("手动场景：更早周无版本 -> 2；上一周无版本 -> 1；已有版本且新建 -> 3；复用 -> 无场景")
    void manualScenesFollowContract() {
        LocalDate olderWeek = LAST_WEEK.minusWeeks(1);
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(olderWeek)),
                eq(ForayAttendanceCalculator.weekEndExclusive(olderWeek)))).thenReturn(List.of(1L));
        when(punchMapper.selectDistinctUserIdsByTimeRange(eq(ForayAttendanceCalculator.weekBegin(LAST_WEEK)),
                eq(ForayAttendanceCalculator.weekEndExclusive(LAST_WEEK)))).thenReturn(List.of(1L));
        when(leaveMapper.selectDistinctUserIdsByDateRange(any(), any())).thenReturn(List.of());
        when(punchMapper.selectListByUserIdAndTimeRange(eq(1L), any(), any())).thenReturn(thirtyHours(1L, olderWeek));
        when(summaryMapper.selectLatestByUserIdAndWeekStart(eq(1L), any())).thenReturn(null);

        ForayAttendanceSettleResultRespVO older = weekService.settleWeekForTenant(olderWeek,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource(), 1L);
        assertEquals(ForayAttendanceSettleSceneEnum.COMPENSATION.getScene(), older.getSettleScene(),
                "目标周早于上一自然周且无版本 -> 2 漏算补偿");

        ForayAttendanceSettleResultRespVO last = weekService.settleWeekForTenant(LAST_WEEK,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource(), 1L);
        assertEquals(ForayAttendanceSettleSceneEnum.NORMAL.getScene(), last.getSettleScene(),
                "上一自然周且无版本 -> 1 正常周结算");

        // 已有版本且指纹变化（selectByFingerprint 默认 null）-> 新版本 -> 3 变更重算
        ForayAttendanceWeeklySummaryDO existing = ForayAttendanceWeeklySummaryDO.builder()
                .id(700L).userId(1L).weekStartDate(LAST_WEEK).calculationVersion(1).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(1L, LAST_WEEK)).thenReturn(existing);
        when(summaryMapper.selectListByUserIdAndWeekStart(1L, LAST_WEEK)).thenReturn(List.of(existing));
        ForayAttendanceSettleResultRespVO changed = weekService.settleWeekForTenant(LAST_WEEK,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource(), 1L);
        assertEquals(ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene(), changed.getSettleScene());

        // 已有版本且指纹相同 -> 复用，不新建版本、无场景
        when(summaryMapper.selectByFingerprint(eq(1L), eq(LAST_WEEK), anyLong(), any(), anyInt(), any()))
                .thenReturn(existing);
        ForayAttendanceSettleResultRespVO reused = weekService.settleWeekForTenant(LAST_WEEK,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource(), 1L);
        assertEquals(0, reused.getCreatedVersions());
        assertEquals(1, reused.getReusedVersions());
        assertNull(reused.getSettleScene(), "复用不新建版本，场景为空");
        assertNull(reused.getItems().get(0).getSettleScene());
    }

    @Test
    @DisplayName("手动单用户：更早周无版本 -> 2 变更重算场景；复用返回空场景")
    void manualSingleUserScene() {
        LocalDate olderWeek = LAST_WEEK.minusWeeks(1);
        when(punchMapper.selectListByUserIdAndTimeRange(eq(1L), any(), any())).thenReturn(thirtyHours(1L, olderWeek));
        when(summaryMapper.selectLatestByUserIdAndWeekStart(1L, olderWeek)).thenReturn(null);
        ForayAttendanceSettleResultRespVO first = weekService.settleSingleUser(1L, olderWeek,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
        assertEquals(ForayAttendanceSettleSceneEnum.COMPENSATION.getScene(), first.getSettleScene());
        assertNotNull(first.getItems());
        assertEquals(1, first.getItems().size());

        // 第二次同数据：默认 selectByFingerprint=null 会新建版本（场景 3），再显式让指纹命中验证复用
        ForayAttendanceWeeklySummaryDO existing = ForayAttendanceWeeklySummaryDO.builder()
                .id(701L).userId(1L).weekStartDate(olderWeek).calculationVersion(2).build();
        when(summaryMapper.selectLatestByUserIdAndWeekStart(1L, olderWeek)).thenReturn(existing);
        when(summaryMapper.selectByFingerprint(eq(1L), eq(olderWeek), anyLong(), any(), anyInt(), any()))
                .thenReturn(existing);
        ForayAttendanceSettleResultRespVO reused = weekService.settleSingleUser(1L, olderWeek,
                cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum.MANUAL.getSource());
        assertNull(reused.getSettleScene());
        assertEquals(1, reused.getReusedVersions());
    }

    @Test
    @DisplayName("场景枚举与结算执行器日志标识：三个入口独立命名")
    void entryIdentifiersAreDistinct() {
        assertEquals(1, ForayAttendanceSettleSceneEnum.NORMAL.getScene());
        assertEquals(2, ForayAttendanceSettleSceneEnum.COMPENSATION.getScene());
        assertEquals(3, ForayAttendanceSettleSceneEnum.CHANGE_RECALC.getScene());
        assertTrue(!cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceSettleJob.HANDLER_NAME.equals(
                cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceCompensationJob.HANDLER_NAME));
        assertTrue(!cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceCompensationJob.HANDLER_NAME.equals(
                cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceChangeRecalcJob.HANDLER_NAME));
    }

    private static List<ForayAttendancePunchDO> thirtyHours(Long userId, LocalDate monday) {
        List<ForayAttendancePunchDO> punches = new ArrayList<>();
        long id = 1;
        for (int i = 0; i < 5; i++) {
            LocalDate day = monday.plusDays(1 + i);
            punches.add(punch(userId, id++, day, "09:00", 1));
            punches.add(punch(userId, id++, day, "15:00", 2));
        }
        return punches;
    }

    private static ForayAttendancePunchDO punch(Long userId, Long id, LocalDate day, String time, Integer type) {
        return ForayAttendancePunchDO.builder().id(id).userId(userId)
                .punchTime(LocalDateTime.of(day, LocalTime.parse(time))).punchType(type).status(0).build();
    }

}
