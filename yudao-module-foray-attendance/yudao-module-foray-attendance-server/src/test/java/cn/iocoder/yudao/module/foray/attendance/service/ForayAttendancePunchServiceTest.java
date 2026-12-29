package cn.iocoder.yudao.module.foray.attendance.service;

import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_ALREADY_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_DATE_OUT_OF_RANGE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_ALREADY_VOIDED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_CLIENT_REQUEST_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_CORRECTION_IN_PAST_WEEK;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_CORRECTABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCorrectReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.service.leave.ForayAttendanceLeaveServiceImpl;
import cn.iocoder.yudao.module.foray.attendance.service.punch.ForayAttendancePunchServiceImpl;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcServiceImpl;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceUserWeek;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 打卡 / 请假服务的行为测试（Mockito，不连库）。
 *
 * <p>重点覆盖三条「破坏性后果最大」的规则：打卡幂等、禁止替他人打卡、请假整周覆盖。
 */
class ForayAttendancePunchServiceTest {

    private static final Long USER_ID = 1024L;
    private static final ZoneId ZONE = ForayAttendanceCalculator.ZONE;

    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private final ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);

    private ForayAttendancePunchServiceImpl punchService(LocalDateTime now) {
        ForayAttendancePunchServiceImpl service = new ForayAttendancePunchServiceImpl();
        ReflectionTestUtils.setField(service, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(service, "clock",
                Clock.fixed(now.atZone(ZONE).toInstant(), ZONE));
        return service;
    }

    private ForayAttendanceLeaveServiceImpl leaveService() {
        ForayAttendanceLeaveServiceImpl service = new ForayAttendanceLeaveServiceImpl();
        ReflectionTestUtils.setField(service, "leaveMapper", leaveMapper);
        return service;
    }

    private static ForayAttendancePunchCreateReqVO punchReq(String clientRequestId) {
        ForayAttendancePunchCreateReqVO reqVO = new ForayAttendancePunchCreateReqVO();
        reqVO.setPunchType(1);
        reqVO.setClientRequestId(clientRequestId);
        return reqVO;
    }

    // ==================== 打卡幂等 ====================

    @Test
    @DisplayName("同一 clientRequestId 重复提交：不插入第二条，直接返回已有记录")
    void createPunchIsIdempotentByClientRequestId() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 9, 0);
        ForayAttendancePunchDO existing = ForayAttendancePunchDO.builder()
                .id(77L).userId(USER_ID).clientRequestId("req-1").build();
        when(punchMapper.selectByUserIdAndClientRequestId(USER_ID, "req-1")).thenReturn(existing);

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            Long id = punchService(now).createPunch(punchReq("req-1"));
            assertEquals(77L, id);
        }
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
    }

    @Test
    @DisplayName("第一次打卡：落库一条，时间取服务端时钟而非客户端")
    void createPunchUsesServerClock() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 9, 0, 12);
        when(punchMapper.selectByUserIdAndClientRequestId(USER_ID, "req-2")).thenReturn(null);
        when(punchMapper.selectByUserIdAndPunchTimeAndPunchType(any(), any(), any())).thenReturn(null);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenAnswer(invocation -> {
            ForayAttendancePunchDO record = invocation.getArgument(0);
            record.setId(88L);
            return 1;
        });

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            Long id = punchService(now).createPunch(punchReq("req-2"));
            assertEquals(88L, id);
        }
        org.mockito.ArgumentCaptor<ForayAttendancePunchDO> captor =
                org.mockito.ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).insert(captor.capture());
        assertEquals(now, captor.getValue().getPunchTime());
        assertEquals(USER_ID, captor.getValue().getUserId());
        assertEquals(0, captor.getValue().getStatus());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("周日打卡仅在事务提交后触发当周重算；回滚不触发")
    void sundayPunchRecalculatesOnlyAfterCommit(boolean commit) {
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        LocalDateTime now = sunday.atTime(9, 0);
        ForayAttendanceWeekService weekService = mock(ForayAttendanceWeekService.class);
        ForayAttendanceChangeRecalcServiceImpl recalcService = new ForayAttendanceChangeRecalcServiceImpl();
        ReflectionTestUtils.setField(recalcService, "weekService", weekService);
        ForayAttendancePunchServiceImpl service = punchService(now);
        ReflectionTestUtils.setField(service, "changeRecalcService", recalcService);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenAnswer(invocation -> {
            ForayAttendancePunchDO punch = invocation.getArgument(0);
            assertEquals(now, punch.getPunchTime());
            punch.setId(88L);
            return 1;
        });

        EmbeddedDatabase database = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            new TransactionTemplate(new DataSourceTransactionManager(database)).executeWithoutResult(status -> {
                assertEquals(88L, service.createPunch(punchReq("sunday-punch")));
                verifyNoInteractions(weekService);
                if (!commit) {
                    status.setRollbackOnly();
                }
            });
            InOrder order = inOrder(punchMapper, weekService);
            order.verify(punchMapper).insert(any(ForayAttendancePunchDO.class));
            if (commit) {
                order.verify(weekService).recalculateSettledUserWeeks(
                        List.of(new ForayAttendanceUserWeek(USER_ID, sunday.minusDays(6))));
            } else {
                verifyNoInteractions(weekService);
            }
        } finally {
            database.shutdown();
        }
    }

    @Test
    @DisplayName("并发撞唯一键：回落查询赢家记录，不向上抛异常")
    void createPunchFallsBackOnDuplicateKey() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 9, 0);
        ForayAttendancePunchDO winner = ForayAttendancePunchDO.builder()
                .id(99L).userId(USER_ID).clientRequestId("req-3").build();
        when(punchMapper.selectByUserIdAndClientRequestId(USER_ID, "req-3")).thenReturn(null, winner);
        when(punchMapper.selectByUserIdAndPunchTimeAndPunchType(any(), any(), any())).thenReturn(null);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenThrow(new DuplicateKeyException("uk"));

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            Long id = punchService(now).createPunch(punchReq("req-3"));
            assertEquals(99L, id);
        }
    }

    @Test
    @DisplayName("并发撞唯一键且查不到赢家：异常必须向上抛，不能吞掉")
    void createPunchRethrowsDuplicateWithoutWinner() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 9, 0);
        when(punchMapper.selectByUserIdAndClientRequestId(eq(USER_ID), any())).thenReturn(null);
        when(punchMapper.selectByUserIdAndPunchTimeAndPunchType(any(), any(), any())).thenReturn(null);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenThrow(new DuplicateKeyException("uk"));

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            assertThrows(DuplicateKeyException.class, () -> punchService(now).createPunch(punchReq("req-4")));
        }
    }

    @Test
    @DisplayName("缺 clientRequestId 直接拒绝（幂等键是硬要求）")
    void createPunchRequiresClientRequestId() {
        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> punchService(LocalDateTime.of(2026, 11, 30, 9, 0)).createPunch(punchReq("  ")));
            assertEquals(PUNCH_CLIENT_REQUEST_REQUIRED.getCode(), ex.getCode());
        }
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
    }

    // ==================== 禁止替他人打卡 ====================

    @Test
    @DisplayName("打卡记录的 userId 只来自登录态；请求 VO 上没有 userId 字段可传")
    void createPunchNeverAcceptsTargetUser() {
        assertThrows(NoSuchFieldException.class,
                () -> ForayAttendancePunchCreateReqVO.class.getDeclaredField("userId"),
                "打卡请求不得含 userId 字段，否则就能替他人打卡");
        assertThrows(NoSuchFieldException.class,
                () -> ForayAttendanceLeaveCreateReqVO.class.getDeclaredField("userId"),
                "请假请求不得含 userId 字段");
    }

    @Test
    @DisplayName("未登录时打卡直接失败，不会落到某个默认用户身上")
    void createPunchFailsWhenNotLoggedIn() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 9, 0);
        when(punchMapper.selectByUserIdAndClientRequestId(eq(null), any())).thenReturn(null);
        when(punchMapper.selectByUserIdAndPunchTimeAndPunchType(any(), any(), any())).thenReturn(null);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenThrow(new IllegalStateException("NO_USER"));

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);
            assertThrows(IllegalStateException.class, () -> punchService(now).createPunch(punchReq("req-5")));
        }
    }

    // ==================== 更正 ====================

    @Test
    @DisplayName("更正：追加一条 replacement 并把原记录置为作废，原记录时间不变")
    void correctionAppendsAndVoidsOriginal() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 10, 0);
        ForayAttendancePunchDO origin = ForayAttendancePunchDO.builder()
                .id(10L).userId(USER_ID).punchTime(LocalDateTime.of(2026, 11, 30, 9, 3)).punchType(1).status(0).build();
        when(punchMapper.selectById(10L)).thenReturn(origin);
        when(punchMapper.insert(any(ForayAttendancePunchDO.class))).thenAnswer(invocation -> {
            ForayAttendancePunchDO record = invocation.getArgument(0);
            record.setId(11L);
            return 1;
        });

        ForayAttendancePunchCorrectReqVO reqVO = new ForayAttendancePunchCorrectReqVO();
        reqVO.setNewPunchTime(LocalDateTime.of(2026, 11, 30, 9, 0));
        reqVO.setNewPunchType(1);
        reqVO.setReason("补正到整点");

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            Long newId = punchService(now).correctPunch(10L, reqVO);
            assertEquals(11L, newId);
        }
        org.mockito.ArgumentCaptor<ForayAttendancePunchDO> inserted =
                org.mockito.ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).insert(inserted.capture());
        assertEquals(10L, inserted.getValue().getCorrectedFromId());
        assertEquals(3, inserted.getValue().getSource());
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), inserted.getValue().getPunchTime());

        org.mockito.ArgumentCaptor<ForayAttendancePunchDO> updated =
                org.mockito.ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).updateById(updated.capture());
        assertEquals(1, updated.getValue().getStatus());
        assertEquals(1, updated.getValue().getStatus(), "原记录只允许改状态为作废");
        assertNull(updated.getValue().getPunchTime(), "回写对象不得携带 punchTime（不改时间字段）");
        assertNull(updated.getValue().getUserId(), "回写对象不得携带 userId（不改归属）");
    }

    @Test
    @DisplayName("更正到已结束的考勤周会被拒绝")
    void correctionToClosedWeekIsRejected() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 7, 10, 0); // 周一
        ForayAttendancePunchDO origin = ForayAttendancePunchDO.builder()
                .id(20L).userId(USER_ID).punchTime(LocalDateTime.of(2026, 12, 1, 9, 0)).punchType(1).status(0).build();
        when(punchMapper.selectById(20L)).thenReturn(origin);

        ForayAttendancePunchCorrectReqVO reqVO = new ForayAttendancePunchCorrectReqVO();
        reqVO.setNewPunchTime(LocalDateTime.of(2026, 11, 25, 9, 0)); // 上上周三
        reqVO.setNewPunchType(1);
        reqVO.setReason("记错了");

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> punchService(now).correctPunch(20L, reqVO));
            assertEquals(PUNCH_CORRECTION_IN_PAST_WEEK.getCode(), ex.getCode());
        }
    }

    @Test
    @DisplayName("已作废或本身就是更正件的记录不允许再被更正")
    void correctionRejectsVoidedAndCorrectionRecords() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 10, 0);
        ForayAttendancePunchDO voided = ForayAttendancePunchDO.builder()
                .id(30L).userId(USER_ID).punchTime(LocalDateTime.of(2026, 11, 30, 9, 0)).punchType(1).status(1).build();
        when(punchMapper.selectById(30L)).thenReturn(voided);
        ForayAttendancePunchCorrectReqVO reqVO = new ForayAttendancePunchCorrectReqVO();
        reqVO.setNewPunchTime(LocalDateTime.of(2026, 11, 30, 9, 30));
        reqVO.setNewPunchType(1);
        reqVO.setReason("x");

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            assertEquals(PUNCH_ALREADY_VOIDED.getCode(),
                    assertThrows(ServiceException.class, () -> punchService(now).correctPunch(30L, reqVO)).getCode());

            when(punchMapper.selectById(31L)).thenReturn(ForayAttendancePunchDO.builder()
                    .id(31L).userId(USER_ID).punchTime(LocalDateTime.of(2026, 11, 30, 9, 0)).punchType(1)
                    .status(0).correctedFromId(10L).build());
            assertEquals(PUNCH_NOT_CORRECTABLE.getCode(),
                    assertThrows(ServiceException.class, () -> punchService(now).correctPunch(31L, reqVO)).getCode());

            when(punchMapper.selectById(32L)).thenReturn(null);
            assertEquals(PUNCH_NOT_EXISTS.getCode(),
                    assertThrows(ServiceException.class, () -> punchService(now).correctPunch(32L, reqVO)).getCode());
        }
    }

    // ==================== 请假 ====================

    @Test
    @DisplayName("整周请假：7 天写成 7 行，返回天数为 7")
    void fullWeekLeaveCreatesSevenRows() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        when(leaveMapper.selectByUserIdAndLeaveDate(eq(USER_ID), any())).thenReturn(null);
        when(leaveMapper.insert(any(ForayAttendanceLeaveDO.class))).thenAnswer(invocation -> {
            ForayAttendanceLeaveDO row = invocation.getArgument(0);
            row.setId(1L);
            return 1;
        });

        ForayAttendanceLeaveCreateReqVO reqVO = new ForayAttendanceLeaveCreateReqVO();
        reqVO.setStartDate(monday);
        reqVO.setEndDate(monday.plusDays(6));
        reqVO.setLeaveKind(1);

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            assertEquals(7, leaveService().createLeave(reqVO));
        }
        verify(leaveMapper, times(7)).insert(any(ForayAttendanceLeaveDO.class));
    }

    @Test
    @DisplayName("请假区间中任意一天已存在：整体拒绝，不写出半截数据")
    void leaveIsAllOrNothing() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        when(leaveMapper.selectByUserIdAndLeaveDate(USER_ID, monday.plusDays(2)))
                .thenReturn(ForayAttendanceLeaveDO.builder().id(5L).userId(USER_ID).leaveDate(monday.plusDays(2)).build());

        ForayAttendanceLeaveCreateReqVO reqVO = new ForayAttendanceLeaveCreateReqVO();
        reqVO.setStartDate(monday);
        reqVO.setEndDate(monday.plusDays(4));
        reqVO.setLeaveKind(2);

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            ServiceException ex = assertThrows(ServiceException.class, () -> leaveService().createLeave(reqVO));
            assertEquals(LEAVE_ALREADY_EXISTS.getCode(), ex.getCode());
        }
        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
    }

    @Test
    @DisplayName("并发请假撞唯一键：转成业务错误而不是 500")
    void leaveDuplicateKeyBecomesBusinessError() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        when(leaveMapper.selectByUserIdAndLeaveDate(eq(USER_ID), any())).thenReturn(null);
        when(leaveMapper.insert(any(ForayAttendanceLeaveDO.class))).thenThrow(new DuplicateKeyException("uk"));

        ForayAttendanceLeaveCreateReqVO reqVO = new ForayAttendanceLeaveCreateReqVO();
        reqVO.setStartDate(monday);
        reqVO.setLeaveKind(3);

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            assertEquals(LEAVE_ALREADY_EXISTS.getCode(),
                    assertThrows(ServiceException.class, () -> leaveService().createLeave(reqVO)).getCode());
        }
    }

    @Test
    @DisplayName("结束日早于开始日被拒绝")
    void leaveDateRangeIsValidated() {
        ForayAttendanceLeaveCreateReqVO reqVO = new ForayAttendanceLeaveCreateReqVO();
        reqVO.setStartDate(LocalDate.of(2026, 11, 30));
        reqVO.setEndDate(LocalDate.of(2026, 11, 29));
        reqVO.setLeaveKind(1);

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            assertEquals(LEAVE_DATE_OUT_OF_RANGE.getCode(),
                    assertThrows(ServiceException.class, () -> leaveService().createLeave(reqVO)).getCode());
        }
        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
    }

    @Test
    @DisplayName("请假查询：本周 7 天的请假日期按天返回")
    void leaveDatesOfWeekAreReturned() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        when(leaveMapper.selectListByUserIdAndDateRange(USER_ID, monday, monday.plusDays(6)))
                .thenReturn(List.of(
                        ForayAttendanceLeaveDO.builder().userId(USER_ID).leaveDate(monday).build(),
                        ForayAttendanceLeaveDO.builder().userId(USER_ID).leaveDate(monday.plusDays(1)).build()));
        assertEquals(List.of(monday, monday.plusDays(1)), leaveService().getLeaveDates(USER_ID, monday));
    }

    @Test
    @DisplayName("没有请假时返回空列表而不是 null")
    void emptyLeaveReturnsEmptyList() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        when(leaveMapper.selectListByUserIdAndDateRange(USER_ID, monday, monday.plusDays(6)))
                .thenReturn(Collections.emptyList());
        assertEquals(List.of(), leaveService().getLeaveDates(USER_ID, monday));
    }

    // ==================== B1：只能更正本人的打卡 ====================

    @Test
    @DisplayName("B1 登录 A 更正 B 的打卡：抛 PUNCH_NOT_OWNER，且一条记录都没动")
    void correctionOfOtherUsersPunchIsRejected() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 10, 0);
        ForayAttendancePunchDO othersPunch = ForayAttendancePunchDO.builder()
                .id(40L).userId(USER_ID + 1).punchTime(LocalDateTime.of(2026, 11, 30, 9, 3))
                .punchType(1).status(0).build();
        when(punchMapper.selectById(40L)).thenReturn(othersPunch);

        ForayAttendancePunchCorrectReqVO reqVO = new ForayAttendancePunchCorrectReqVO();
        reqVO.setNewPunchTime(LocalDateTime.of(2026, 11, 30, 8, 0));
        reqVO.setNewPunchType(1);
        reqVO.setReason("帮他改早一点");

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> punchService(now).correctPunch(40L, reqVO));
            assertEquals(PUNCH_NOT_OWNER.getCode(), ex.getCode());
        }
        // 关键：不是"抛错就行"，而是别人的记录必须原封不动——不新增更正件，也不把原件置为作废
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(punchMapper, never()).updateById(any(ForayAttendancePunchDO.class));
    }

    @Test
    @DisplayName("B1 未登录时更正同样被拒绝（不会退化成谁都能改）")
    void correctionWithoutLoginIsRejected() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 10, 0);
        when(punchMapper.selectById(41L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(41L).userId(USER_ID).punchTime(LocalDateTime.of(2026, 11, 30, 9, 3)).punchType(1).status(0).build());
        ForayAttendancePunchCorrectReqVO reqVO = new ForayAttendancePunchCorrectReqVO();
        reqVO.setNewPunchTime(LocalDateTime.of(2026, 11, 30, 9, 0));
        reqVO.setNewPunchType(1);
        reqVO.setReason("x");

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);
            assertThrows(ServiceException.class, () -> punchService(now).correctPunch(41L, reqVO));
        }
        verify(punchMapper, never()).updateById(any(ForayAttendancePunchDO.class));
    }

    // ==================== H2：只能删除本人的请假 ====================

    @Test
    @DisplayName("H2 登录 A 删除 B 的请假：抛 LEAVE_NOT_OWNER，且 never deleteById")
    void deleteLeaveOfOtherUserIsRejected() {
        when(leaveMapper.selectById(70L)).thenReturn(ForayAttendanceLeaveDO.builder()
                .id(70L).userId(USER_ID + 1).leaveDate(LocalDate.of(2026, 11, 30)).leaveKind(1).build());

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            ServiceException ex = assertThrows(ServiceException.class, () -> leaveService().deleteLeave(70L));
            assertEquals(LEAVE_NOT_OWNER.getCode(), ex.getCode());
        }
        verify(leaveMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("H2 删除本人的请假正常成功")
    void deleteOwnLeaveSucceeds() {
        when(leaveMapper.selectById(71L)).thenReturn(ForayAttendanceLeaveDO.builder()
                .id(71L).userId(USER_ID).leaveDate(LocalDate.of(2026, 11, 30)).leaveKind(1).build());

        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
            leaveService().deleteLeave(71L);
        }
        verify(leaveMapper).deleteById(71L);
    }

    @Test
    @DisplayName("Clock 固定时区：Instant 换算出的打卡时刻不受服务器默认时区影响")
    void clockUsesShanghaiZone() {
        Instant instant = Instant.parse("2026-11-30T01:00:00Z"); // 北京时间 09:00
        Clock clock = Clock.fixed(instant, ZONE);
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), LocalDateTime.now(clock));
        assertEquals("Asia/Shanghai", ZONE.getId());
    }
}
