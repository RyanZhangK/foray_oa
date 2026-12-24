package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceSubmitVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.AttendanceRequestMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_CORRECTION_FIELD_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_EXISTS_AT_APPROVAL;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_OVERLAP;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_TIME_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LEAVE_TIME_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_LOGIN_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NO_LEADER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_WITHDRAWABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_ORIGINAL_ALREADY_RESUBMITTED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_ORIGINAL_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_DUPLICATED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_EXISTS_AT_APPROVAL;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_NOT_CORRECTABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_PUNCH_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_TYPE_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 假勤申请（OA-11a）行为测试（Mockito，不连库）。
 *
 * <p>覆盖契约 §4 的关键不变量：审批通过才生效、直属负责人服务端解析（防自审）、
 * 驳回改额重提关联原单、撤回取消 BPM、管理员更正留痕、幂等回调只生效一次、猜 ID 不泄露。
 */
class AttendanceRequestServiceTest {

    private static final Long USER_ID = 9001L;
    private static final Long LEADER_ID = 9002L;
    private static final Long REQUEST_ID = 501L;
    private static final String PID = "pid-501";
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 30);

    private final AttendanceRequestMapper requestMapper = mock(AttendanceRequestMapper.class);
    private final ForayAttendancePunchMapper punchMapper = mock(ForayAttendancePunchMapper.class);
    private final ForayAttendanceLeaveMapper leaveMapper = mock(ForayAttendanceLeaveMapper.class);
    private final AttendanceRequestBpmGateway bpmGateway = mock(AttendanceRequestBpmGateway.class);
    private final ForayAttendanceChangeRecalcService recalcService = mock(ForayAttendanceChangeRecalcService.class);

    private AttendanceRequestServiceImpl requestService;
    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(null);
        requestService = new AttendanceRequestServiceImpl();
        ReflectionTestUtils.setField(requestService, "requestMapper", requestMapper);
        ReflectionTestUtils.setField(requestService, "punchMapper", punchMapper);
        ReflectionTestUtils.setField(requestService, "leaveMapper", leaveMapper);
        ReflectionTestUtils.setField(requestService, "bpmGateway", bpmGateway);
        ReflectionTestUtils.setField(requestService, "changeRecalcService", recalcService);

        security = mockStatic(SecurityFrameworkUtils.class);
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);

        when(bpmGateway.resolveApprover(USER_ID)).thenReturn(LEADER_ID);
        when(bpmGateway.startProcess(any(), eq(LEADER_ID))).thenReturn(PID);
        when(requestMapper.insert(any(AttendanceRequestDO.class))).thenAnswer(invocation -> {
            ((AttendanceRequestDO) invocation.getArgument(0)).setId(REQUEST_ID);
            return 1;
        });
        when(requestMapper.updateProcessInstanceId(anyLong(), anyString())).thenReturn(1);
        when(leaveMapper.selectListByUserIdAndDateRange(anyLong(), any(), any())).thenReturn(List.of());
        when(punchMapper.selectNormalByUserIdAndPunchTimeAndPunchType(anyLong(), any(), any())).thenReturn(null);
        when(requestMapper.selectListByUserIdAndTypeAndStatus(anyLong(), anyString(), anyString())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        security.close();
        TenantContextHolder.clear();
    }

    // ==================== 提交：审批通过前不产生考勤效果 ====================

    @Test
    @DisplayName("提交请假：只落 PENDING 申请并发起 BPM，不写请假行、不触发重算")
    void submitLeaveOnlyStartsBpm() {
        AttendanceSubmitVO vo = leaveReq("k-leave-1");

        Long id = requestService.submit(vo);

        assertEquals(REQUEST_ID, id);
        ArgumentCaptor<AttendanceRequestDO> captor = ArgumentCaptor.forClass(AttendanceRequestDO.class);
        verify(requestMapper).insert(captor.capture());
        AttendanceRequestDO saved = captor.getValue();
        assertEquals(USER_ID, saved.getUserId(), "申请人只取登录态");
        assertEquals("LEAVE", saved.getType());
        assertEquals("PENDING", saved.getStatus());
        assertEquals("k-leave-1", saved.getRequestKey());
        assertEquals(LEADER_ID, saved.getApproverId(), "审批人来自服务端上溯");
        assertEquals(vo.getStartTime(), saved.getStartTime());
        assertEquals(vo.getEndTime(), saved.getEndTime());
        assertNull(saved.getPunchTime(), "另一类型的字段不落库");
        assertNull(saved.getPunchType());
        verify(bpmGateway).startProcess(saved, LEADER_ID);
        verify(requestMapper).updateProcessInstanceId(REQUEST_ID, PID);
        verify(requestMapper).lockOwner(0L, USER_ID);
        // 审批通过前无任何考勤效果
        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("提交补卡：无关联原打卡时 punchId/correctedFrom 不落库，但仍校验目标时刻未重复")
    void submitCorrectionWithoutOriginal() {
        AttendanceSubmitVO vo = correctionReq("k-cor-1", null, MONDAY.plusDays(1).atTime(9, 0), 1);

        requestService.submit(vo);

        ArgumentCaptor<AttendanceRequestDO> captor = ArgumentCaptor.forClass(AttendanceRequestDO.class);
        verify(requestMapper).insert(captor.capture());
        AttendanceRequestDO saved = captor.getValue();
        assertEquals("CORRECTION", saved.getType());
        assertEquals(MONDAY.plusDays(1).atTime(9, 0), saved.getPunchTime());
        assertEquals(1, saved.getPunchType());
        assertNull(saved.getStartTime());
        assertNull(saved.getEndTime());
        assertNull(saved.getPunchId());
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("同一 requestKey 重放：返回已有申请编号，不再发起第二个 BPM 流程")
    void submitIsIdempotentByRequestKey() {
        AttendanceRequestDO existing = request(REQUEST_ID, "LEAVE", "PENDING", null);
        when(requestMapper.selectByUserIdAndRequestKey(USER_ID, "k-dup")).thenReturn(existing);

        Long id = requestService.submit(leaveReq("k-dup"));

        assertEquals(REQUEST_ID, id);
        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    @DisplayName("同一 requestKey 并发撞唯一键：回落返回赢家编号，不报错、不重复发起 BPM")
    void submitReplayReturnsWinnerOnDuplicateKey() {
        when(requestMapper.insert(any(AttendanceRequestDO.class))).thenThrow(new DuplicateKeyException("uq_key"));
        AttendanceRequestDO winner = request(777L, "LEAVE", "PENDING", PID);
        when(requestMapper.selectByUserIdAndRequestKey(USER_ID, "k-race")).thenReturn(null, winner);

        Long id = requestService.submit(leaveReq("k-race"));

        assertEquals(777L, id);
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    @DisplayName("类型非法 / 请假时间缺失或倒置 / 补卡缺字段：提交前就拒绝")
    void submitValidatesFields() {
        AttendanceSubmitVO badType = leaveReq("k-x");
        badType.setType("OVERTIME");
        assertServiceError(REQUEST_TYPE_INVALID, () -> requestService.submit(badType));

        AttendanceSubmitVO noTime = new AttendanceSubmitVO();
        noTime.setType("LEAVE");
        noTime.setRequestKey("k-y");
        noTime.setReason("r");
        assertServiceError(REQUEST_LEAVE_TIME_REQUIRED, () -> requestService.submit(noTime));

        AttendanceSubmitVO reversed = leaveReq("k-z");
        reversed.setEndTime(reversed.getStartTime().minusHours(1));
        assertServiceError(REQUEST_LEAVE_TIME_INVALID, () -> requestService.submit(reversed));

        AttendanceSubmitVO noPunch = new AttendanceSubmitVO();
        noPunch.setType("CORRECTION");
        noPunch.setRequestKey("k-w");
        noPunch.setReason("r");
        assertServiceError(REQUEST_CORRECTION_FIELD_REQUIRED, () -> requestService.submit(noPunch));

        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
    }

    @Test
    @DisplayName("未登录：提交 / 查询都拒绝")
    void loginRequired() {
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

        assertServiceError(REQUEST_LOGIN_REQUIRED, () -> requestService.submit(leaveReq("k-login")));
        assertServiceError(REQUEST_LOGIN_REQUIRED, () -> requestService.get(REQUEST_ID));
        assertServiceError(REQUEST_LOGIN_REQUIRED, () -> requestService.getMyPage(new AttendanceRequestPageReqVO()));
    }

    // ==================== 直属负责人解析与防自审 ====================

    @Test
    @DisplayName("审批人解析失败（本部门及上级均无可用负责人）：直接拒绝，不落申请、不建流程")
    void submitRejectsWhenNoLeader() {
        when(bpmGateway.resolveApprover(USER_ID)).thenThrow(exception(REQUEST_NO_LEADER, "无人可用"));

        assertServiceError(REQUEST_NO_LEADER, () -> requestService.submit(leaveReq("k-noleader")));

        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    @DisplayName("审批通过回调的审批人始终用服务端解析结果，不接受入参")
    void approverAlwaysFromResolvedServerValue() {
        requestService.submit(leaveReq("k-approver"));

        ArgumentCaptor<AttendanceRequestDO> captor = ArgumentCaptor.forClass(AttendanceRequestDO.class);
        verify(requestMapper).insert(captor.capture());
        assertEquals(LEADER_ID, captor.getValue().getApproverId());
    }

    // ==================== 重叠 / 重复校验 ====================

    @Test
    @DisplayName("请假与已登记请假重叠：拒绝并列出占用日期")
    void submitRejectsOverlapWithExistingLeave() {
        ForayAttendanceLeaveDO existing = ForayAttendanceLeaveDO.builder()
                .userId(USER_ID).leaveDate(MONDAY).leaveKind(1).build();
        when(leaveMapper.selectListByUserIdAndDateRange(eq(USER_ID), any(), any())).thenReturn(List.of(existing));

        ServiceException ex = assertServiceError(REQUEST_LEAVE_OVERLAP,
                () -> requestService.submit(leaveReq("k-overlap")));

        assertTrue(ex.getMessage().contains(MONDAY.toString()), "错误信息要指出占用的日期");
        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
    }

    @Test
    @DisplayName("请假与审批中的请假申请重叠：拒绝（阻止两个重叠申请同时在途）")
    void submitRejectsOverlapWithPendingLeave() {
        AttendanceRequestDO pending = request(601L, "LEAVE", "PENDING", "pid-601");
        pending.setStartTime(MONDAY.atTime(10, 0));
        pending.setEndTime(MONDAY.atTime(12, 0));
        when(requestMapper.selectListByUserIdAndTypeAndStatus(USER_ID, "LEAVE", "PENDING")).thenReturn(List.of(pending));

        assertServiceError(REQUEST_LEAVE_OVERLAP, () -> requestService.submit(leaveReq("k-overlap2")));

        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    @DisplayName("补卡关联他人 / 已作废 / 本身就是更正记录的打卡：逐类拒绝")
    void submitRejectsUnusableOriginalPunch() {
        LocalDateTime when = MONDAY.atTime(9, 0);
        AttendanceSubmitVO vo = correctionReq("k-cor-own", 88L, when, 1);
        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID + 1).status(0).build());
        assertServiceError(REQUEST_PUNCH_NOT_OWNER, () -> requestService.submit(vo));

        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID).status(1).build());
        assertServiceError(REQUEST_PUNCH_NOT_CORRECTABLE, () -> requestService.submit(vo));

        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID).status(0).correctedFromId(77L).build());
        assertServiceError(REQUEST_PUNCH_NOT_CORRECTABLE, () -> requestService.submit(vo));

        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
    }

    @Test
    @DisplayName("补卡目标时刻已有同类型有效打卡：拒绝（与审批生效时同一检查）")
    void submitRejectsWhenNormalPunchAlreadyExists() {
        LocalDateTime when = MONDAY.atTime(9, 0);
        when(punchMapper.selectNormalByUserIdAndPunchTimeAndPunchType(USER_ID, when, 1))
                .thenReturn(ForayAttendancePunchDO.builder().id(50L).userId(USER_ID).status(0).build());

        assertServiceError(REQUEST_PUNCH_DUPLICATED,
                () -> requestService.submit(correctionReq("k-cor-dup", null, when, 1)));

        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
    }

    @Test
    @DisplayName("已有同目标或同原打卡的在途补卡申请：拒绝重复在途")
    void submitRejectsPendingDuplicateCorrection() {
        LocalDateTime when = MONDAY.atTime(9, 0);
        AttendanceRequestDO pending = request(602L, "CORRECTION", "PENDING", "pid-602");
        pending.setPunchTime(when);
        pending.setPunchType(1);
        pending.setPunchId(88L);
        when(requestMapper.selectListByUserIdAndTypeAndStatus(USER_ID, "CORRECTION", "PENDING"))
                .thenReturn(List.of(pending));

        assertServiceError(REQUEST_PUNCH_DUPLICATED,
                () -> requestService.submit(correctionReq("k-cor-dup2", null, when, 1)));
        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID).punchTime(when.minusDays(1)).punchType(1).status(0).build());
        assertServiceError(REQUEST_PUNCH_DUPLICATED,
                () -> requestService.submit(correctionReq("k-cor-dup3", 88L, when.plusHours(1), 1)));
    }

    // ==================== 驳回后改额重提 ====================

    @Test
    @DisplayName("重提：只允许关联本人、同类型、已驳回的原申请")
    void submitRejectsInvalidOriginal() {
        AttendanceRequestDO other = request(700L, "LEAVE", "REJECTED", "pid-700");
        other.setUserId(USER_ID + 1);
        when(requestMapper.selectById(700L)).thenReturn(other);
        assertServiceError(REQUEST_ORIGINAL_INVALID, () -> requestService.submit(resubmitReq("k-re1", 700L)));

        AttendanceRequestDO approved = request(701L, "LEAVE", "APPROVED", "pid-701");
        when(requestMapper.selectById(701L)).thenReturn(approved);
        assertServiceError(REQUEST_ORIGINAL_INVALID, () -> requestService.submit(resubmitReq("k-re2", 701L)));

        AttendanceRequestDO wrongType = request(702L, "CORRECTION", "REJECTED", "pid-702");
        when(requestMapper.selectById(702L)).thenReturn(wrongType);
        assertServiceError(REQUEST_ORIGINAL_INVALID, () -> requestService.submit(resubmitReq("k-re3", 702L)));

        AttendanceRequestDO rejected = request(703L, "LEAVE", "REJECTED", "pid-703");
        when(requestMapper.selectById(703L)).thenReturn(rejected);
        when(requestMapper.selectByOriginalId(703L)).thenReturn(request(704L, "LEAVE", "PENDING", "pid-704"));
        assertServiceError(REQUEST_ORIGINAL_ALREADY_RESUBMITTED,
                () -> requestService.submit(resubmitReq("k-re4", 703L)));

        verify(requestMapper, never()).insert(any(AttendanceRequestDO.class));
    }

    @Test
    @DisplayName("重提：新 requestKey 新申请、originalId 关联原单，旧任务与新任务互不干扰")
    void resubmitCreatesNewRequestLinkedToOriginal() {
        AttendanceRequestDO rejected = request(703L, "LEAVE", "REJECTED", "pid-703");
        when(requestMapper.selectById(703L)).thenReturn(rejected);
        when(requestMapper.selectByOriginalId(703L)).thenReturn(null);

        Long id = requestService.submit(resubmitReq("k-resubmit", 703L));

        assertEquals(REQUEST_ID, id);
        ArgumentCaptor<AttendanceRequestDO> captor = ArgumentCaptor.forClass(AttendanceRequestDO.class);
        verify(requestMapper).insert(captor.capture());
        AttendanceRequestDO saved = captor.getValue();
        assertEquals(703L, saved.getOriginalId(), "新申请关联原单");
        assertEquals("k-resubmit", saved.getRequestKey(), "重提必须换新键");
        assertEquals("PENDING", saved.getStatus());
        verify(bpmGateway).startProcess(saved, LEADER_ID);
    }

    // ==================== 撤回 ====================

    @Test
    @DisplayName("撤回：先取消 BPM，再条件迁移 PENDING → WITHDRAWN（决策人=申请人）")
    void withdrawCancelsProcessThenMarksWithdrawn() {
        AttendanceRequestDO pending = request(REQUEST_ID, "LEAVE", "PENDING", PID);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "WITHDRAWN", USER_ID,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW)).thenReturn(1);

        requestService.withdraw(REQUEST_ID);

        verify(bpmGateway).cancelProcess(pending, AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
        verify(requestMapper).updateStatusIfPending(REQUEST_ID, PID, "WITHDRAWN", USER_ID,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
    }

    @Test
    @DisplayName("撤回：他人申请 / 非审批中 / 猜 ID 都拒绝，且不取消任何 BPM 流程")
    void withdrawRejectsIllegalCases() {
        AttendanceRequestDO other = request(REQUEST_ID, "LEAVE", "PENDING", PID);
        other.setUserId(USER_ID + 1);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(other);
        assertServiceError(REQUEST_NOT_OWNER, () -> requestService.withdraw(REQUEST_ID));

        AttendanceRequestDO approved = request(REQUEST_ID, "LEAVE", "APPROVED", PID);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(approved);
        assertServiceError(REQUEST_NOT_WITHDRAWABLE, () -> requestService.withdraw(REQUEST_ID));

        when(requestMapper.selectById(REQUEST_ID)).thenReturn(null);
        assertServiceError(cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_EXISTS,
                () -> requestService.withdraw(REQUEST_ID));

        verify(bpmGateway, never()).cancelProcess(any(), any());
    }

    @Test
    @DisplayName("撤回：BPM 取消事件同步抢先迁移到 WITHDRAWN 时，本地更新 0 行也视为成功")
    void withdrawAcceptsWhenCallbackAlreadyMarkedWithdrawn() {
        AttendanceRequestDO pending = request(REQUEST_ID, "LEAVE", "PENDING", PID);
        AttendanceRequestDO withdrawn = request(REQUEST_ID, "LEAVE", "WITHDRAWN", PID);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(pending, pending, withdrawn);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "WITHDRAWN", USER_ID,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW)).thenReturn(0);

        requestService.withdraw(REQUEST_ID);

        verify(bpmGateway).cancelProcess(any(), any());
    }

    // ==================== BPM 回调：幂等 / 审批通过才生效 ====================

    @Test
    @DisplayName("审批通过（请假）：状态迁移一次，按天写请假行并登记受影响周重算")
    void approveLeaveCreatesLeaveRowsAndRecalc() {
        AttendanceRequestDO pending = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.plusDays(2).atTime(18, 0));
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        ArgumentCaptor<ForayAttendanceLeaveDO> captor = ArgumentCaptor.forClass(ForayAttendanceLeaveDO.class);
        verify(leaveMapper, times(3)).insert(captor.capture());
        List<LocalDate> dates = captor.getAllValues().stream().map(ForayAttendanceLeaveDO::getLeaveDate).toList();
        assertEquals(List.of(MONDAY, MONDAY.plusDays(1), MONDAY.plusDays(2)), dates);
        for (ForayAttendanceLeaveDO leave : captor.getAllValues()) {
            assertEquals(USER_ID, leave.getUserId());
            assertEquals("家里有事", leave.getReason());
        }
        verify(recalcService).recalcForUserWeeks(USER_ID, List.of(MONDAY, MONDAY.plusDays(1), MONDAY.plusDays(2)));
    }

    @Test
    @DisplayName("重复 / 过期审批通过回调：条件更新 0 行即忽略，不再写第二条请假/补卡")
    void duplicateApproveCallbackIgnored() {
        AttendanceRequestDO approved = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        approved.setStatus("APPROVED");
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(approved);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(0);

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("审批通过时日期已被占用：抛错让 BPM 审批一起回滚，绝不重复入账")
    void approveLeaveThrowsWhenDateOccupied() {
        AttendanceRequestDO pending = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);
        when(leaveMapper.selectByUserIdAndLeaveDate(USER_ID, MONDAY)).thenReturn(
                ForayAttendanceLeaveDO.builder().userId(USER_ID).leaveDate(MONDAY).leaveKind(1).build());

        assertServiceError(REQUEST_LEAVE_EXISTS_AT_APPROVAL,
                () -> requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                        BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null));

        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("驳回：只记 REJECTED + 原因，不产生任何考勤效果")
    void rejectMarksRejectedWithoutEffect() {
        AttendanceRequestDO pending = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "REJECTED", LEADER_ID, "材料不足")).thenReturn(1);

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.REJECT.getStatus(), "材料不足");

        verify(requestMapper).updateStatusIfPending(REQUEST_ID, PID, "REJECTED", LEADER_ID, "材料不足");
        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("撤回回调（CANCEL）：把仍 PENDING 的申请迁到 WITHDRAWN，决策人=申请人")
    void cancelCallbackMarksWithdrawn() {
        AttendanceRequestDO pending = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "WITHDRAWN", USER_ID,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW)).thenReturn(1);

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.CANCEL.getStatus(), AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);

        verify(requestMapper).updateStatusIfPending(REQUEST_ID, PID, "WITHDRAWN", USER_ID,
                AttendanceRequestBpmConstants.CANCEL_REASON_WITHDRAW);
    }

    @Test
    @DisplayName("中间态 / 未知流程 / 业务键不一致：回调一律忽略，不改任何状态")
    void nonTerminalOrMismatchedEventsIgnored() {
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(
                leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0)));

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.RUNNING.getStatus(), null);
        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID + 1),
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);
        requestService.handleProcessStatus("pid-unknown", null,
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);
        requestService.handleProcessStatus(null, null,
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        verify(requestMapper, never()).updateStatusIfPending(anyLong(), anyString(), anyString(), any(), any());
        verify(leaveMapper, never()).insert(any(ForayAttendanceLeaveDO.class));
    }

    // ==================== 审批通过（补卡）：管理员更正留痕 ====================

    @Test
    @DisplayName("补卡生效（关联原打卡）：新行 source=CORRECTION 且记录原因与原打卡，原行只置 VOIDED，两处受影响周都重算")
    void approveCorrectionWithOriginalVoidsAndReplaces() {
        LocalDateTime originalTime = MONDAY.atTime(18, 0);
        LocalDateTime newTime = MONDAY.plusDays(1).atTime(9, 0);
        AttendanceRequestDO pending = correctionRequest(REQUEST_ID, PID, 88L, newTime, 1);
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);
        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID).punchTime(originalTime).punchType(2)
                .source(1).deviceId("dev-1").status(0).build());

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        ArgumentCaptor<ForayAttendancePunchDO> inserted = ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).insert(inserted.capture());
        ForayAttendancePunchDO replacement = inserted.getValue();
        assertEquals(USER_ID, replacement.getUserId());
        assertEquals(newTime, replacement.getPunchTime());
        assertEquals(1, replacement.getPunchType());
        assertEquals(3, replacement.getSource(), "source=3 更正补录");
        assertEquals(88L, replacement.getCorrectedFromId(), "指向被更正的原打卡");
        assertEquals("家里有事", replacement.getCorrectionNote(), "管理员更正必须记录原因");
        assertTrue(replacement.getClientRequestId().contains(String.valueOf(REQUEST_ID)),
                "clientRequestId 与申请绑定，重放不会重复入账");
        assertEquals(0, replacement.getStatus());
        assertEquals("dev-1", replacement.getDeviceId());

        ArgumentCaptor<ForayAttendancePunchDO> voided = ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).updateById(voided.capture());
        assertEquals(88L, voided.getValue().getId());
        assertEquals(1, voided.getValue().getStatus(), "原打卡只改状态为已作废，时间保持原值可追溯");

        verify(recalcService).recalcForUserWeeks(USER_ID, List.of(newTime.toLocalDate(), originalTime.toLocalDate()));
    }

    @Test
    @DisplayName("补卡生效（无关联原打卡）：写入一条补卡行，不更新原打卡")
    void approveCorrectionWithoutOriginal() {
        LocalDateTime newTime = MONDAY.atTime(9, 0);
        AttendanceRequestDO pending = correctionRequest(REQUEST_ID, PID, null, newTime, 1);
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);

        requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null);

        ArgumentCaptor<ForayAttendancePunchDO> inserted = ArgumentCaptor.forClass(ForayAttendancePunchDO.class);
        verify(punchMapper).insert(inserted.capture());
        assertNull(inserted.getValue().getCorrectedFromId());
        verify(punchMapper, never()).updateById(any(ForayAttendancePunchDO.class));
        verify(recalcService).recalcForUserWeeks(USER_ID, List.of(MONDAY));
    }

    @Test
    @DisplayName("补卡生效时目标时刻已有有效打卡：抛错回滚，不重复入账")
    void approveCorrectionThrowsWhenNormalPunchExists() {
        LocalDateTime newTime = MONDAY.atTime(9, 0);
        AttendanceRequestDO pending = correctionRequest(REQUEST_ID, PID, null, newTime, 1);
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);
        when(punchMapper.selectNormalByUserIdAndPunchTimeAndPunchType(USER_ID, newTime, 1))
                .thenReturn(ForayAttendancePunchDO.builder().id(50L).userId(USER_ID).status(0).build());

        assertServiceError(REQUEST_PUNCH_EXISTS_AT_APPROVAL,
                () -> requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                        BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null));

        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    @Test
    @DisplayName("补卡生效时原打卡在审批期间被作废/已更正：抛错回滚，不重复更正")
    void approveCorrectionThrowsWhenOriginalUnusable() {
        LocalDateTime newTime = MONDAY.atTime(9, 0);
        AttendanceRequestDO pending = correctionRequest(REQUEST_ID, PID, 88L, newTime, 1);
        when(requestMapper.selectByProcessInstanceId(PID)).thenReturn(pending);
        when(requestMapper.updateStatusIfPending(REQUEST_ID, PID, "APPROVED", LEADER_ID, null)).thenReturn(1);
        when(punchMapper.selectById(88L)).thenReturn(ForayAttendancePunchDO.builder()
                .id(88L).userId(USER_ID).punchTime(MONDAY.atTime(8, 0)).punchType(1).status(1).build());

        assertServiceError(REQUEST_PUNCH_NOT_CORRECTABLE,
                () -> requestService.handleProcessStatus(PID, String.valueOf(REQUEST_ID),
                        BpmProcessInstanceStatusEnum.APPROVE.getStatus(), null));

        verify(punchMapper, never()).insert(any(ForayAttendancePunchDO.class));
        verify(recalcService, never()).recalcForUserWeeks(anyLong(), any());
    }

    // ==================== 本人详情 / 分页 ====================

    @Test
    @DisplayName("详情：猜别人 ID 只得到「不属于本人」，不泄露状态/时间/原因")
    void getRejectsGuessingOthersRequest() {
        AttendanceRequestDO other = request(REQUEST_ID, "LEAVE", "APPROVED", PID);
        other.setUserId(USER_ID + 1);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(other);

        assertServiceError(REQUEST_NOT_OWNER, () -> requestService.get(REQUEST_ID));

        when(requestMapper.selectById(REQUEST_ID)).thenReturn(null);
        assertServiceError(cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.REQUEST_NOT_EXISTS,
                () -> requestService.get(REQUEST_ID));
    }

    @Test
    @DisplayName("详情：跨租户行（即使 userId 相同）同样按不属于本人拒绝")
    void getRejectsCrossTenantRequest() {
        AttendanceRequestDO foreign = request(REQUEST_ID, "LEAVE", "APPROVED", PID);
        foreign.setTenantId(2L); // 当前测试租户上下文为空 → 解析为 0
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(foreign);

        assertServiceError(REQUEST_NOT_OWNER, () -> requestService.get(REQUEST_ID));
    }

    @Test
    @DisplayName("详情：单组织默认 tenantId=0 的本人申请仍可读（不误伤历史数据）")
    void getAllowsDefaultZeroTenantOwnRequest() {
        AttendanceRequestDO own = request(REQUEST_ID, "LEAVE", "APPROVED", PID);
        own.setTenantId(0L);
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(own);

        assertEquals(REQUEST_ID, requestService.get(REQUEST_ID).getId());
    }

    @Test
    @DisplayName("详情（审批中）：当前处理人取 BPM 运行任务实时 assignee（handover 后立即可见），回退 approverId")
    void getReturnsRealtimeCurrentHandler() {
        AttendanceRequestDO pending = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(pending);
        when(bpmGateway.getCurrentAssigneeUserIds(PID)).thenReturn(List.of(777L));

        AttendanceRequestRespVO vo = requestService.get(REQUEST_ID);

        assertEquals(777L, vo.getCurrentHandlerId(), "实时处理人优先于 approverId 快照");
        assertEquals(LEADER_ID, vo.getApproverId());
        assertEquals(1, vo.getHistory().size(), "审批中只有提交一条历史");
        assertEquals("PENDING", vo.getHistory().get(0).getStatus());
        assertEquals(USER_ID, vo.getHistory().get(0).getUserId());

        // BPM 不可得（空列表 / 异常已由网关吞掉返回空）：回退 approverId
        when(bpmGateway.getCurrentAssigneeUserIds(PID)).thenReturn(List.of());
        assertEquals(LEADER_ID, requestService.get(REQUEST_ID).getCurrentHandlerId());
    }

    @Test
    @DisplayName("详情（终态）：无当前处理人，历史两条（提交 + 终态决策），终态历史带决策人")
    void getReturnsTerminalHistory() {
        AttendanceRequestDO approved = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        approved.setStatus("APPROVED");
        approved.setDecisionUserId(LEADER_ID);
        approved.setDecisionReason(null);
        approved.setCreateTime(MONDAY.atTime(8, 0));
        approved.setUpdateTime(MONDAY.atTime(10, 0));
        when(requestMapper.selectById(REQUEST_ID)).thenReturn(approved);

        AttendanceRequestRespVO vo = requestService.get(REQUEST_ID);

        assertNull(vo.getCurrentHandlerId());
        assertEquals(2, vo.getHistory().size());
        assertEquals("PENDING", vo.getHistory().get(0).getStatus());
        assertEquals(MONDAY.atTime(8, 0), vo.getHistory().get(0).getTime());
        assertEquals("APPROVED", vo.getHistory().get(1).getStatus());
        assertEquals(LEADER_ID, vo.getHistory().get(1).getUserId());
        assertEquals(MONDAY.atTime(10, 0), vo.getHistory().get(1).getTime());
        verify(bpmGateway, never()).getCurrentAssigneeUserIds(any());
    }

    @Test
    @DisplayName("本人分页：强制按登录人查询，逐行映射并保留总数")
    void myPageMapsRows() {
        AttendanceRequestDO first = leaveRequest(REQUEST_ID, PID, MONDAY.atTime(9, 0), MONDAY.atTime(18, 0));
        AttendanceRequestDO second = request(502L, "CORRECTION", "REJECTED", "pid-502");
        second.setDecisionUserId(LEADER_ID);
        second.setDecisionReason("不符合");
        when(requestMapper.selectPageByUserId(eq(USER_ID), any(AttendanceRequestPageReqVO.class)))
                .thenReturn(new PageResult<>(Arrays.asList(first, second), 2L));

        PageResult<AttendanceRequestRespVO> page = requestService.getMyPage(new AttendanceRequestPageReqVO());

        assertEquals(2L, page.getTotal());
        assertEquals(2, page.getList().size());
        assertEquals("PENDING", page.getList().get(0).getStatus());
        assertEquals("REJECTED", page.getList().get(1).getStatus());
        assertEquals(2, page.getList().get(1).getHistory().size());
        verify(requestMapper).selectPageByUserId(eq(USER_ID), any(AttendanceRequestPageReqVO.class));
    }

    // ==================== 构造与断言辅助 ====================

    private static AttendanceSubmitVO leaveReq(String key) {
        AttendanceSubmitVO vo = new AttendanceSubmitVO();
        vo.setType("LEAVE");
        vo.setRequestKey(key);
        vo.setStartTime(MONDAY.atTime(9, 0));
        vo.setEndTime(MONDAY.atTime(18, 0));
        vo.setReason("家里有事");
        return vo;
    }

    private static AttendanceSubmitVO resubmitReq(String key, Long originalId) {
        AttendanceSubmitVO vo = leaveReq(key);
        vo.setOriginalId(originalId);
        return vo;
    }

    private static AttendanceSubmitVO correctionReq(String key, Long punchId, LocalDateTime punchTime, Integer punchType) {
        AttendanceSubmitVO vo = new AttendanceSubmitVO();
        vo.setType("CORRECTION");
        vo.setRequestKey(key);
        vo.setPunchId(punchId);
        vo.setPunchTime(punchTime);
        vo.setPunchType(punchType);
        vo.setReason("家里有事");
        return vo;
    }

    private static AttendanceRequestDO request(Long id, String type, String status, String pid) {
        return AttendanceRequestDO.builder()
                .id(id).userId(USER_ID).type(type).requestKey("k-" + id)
                .status(status).processInstanceId(pid).approverId(LEADER_ID)
                .reason("家里有事").build();
    }

    private static AttendanceRequestDO leaveRequest(Long id, String pid, LocalDateTime start, LocalDateTime end) {
        AttendanceRequestDO request = request(id, "LEAVE", "PENDING", pid);
        request.setStartTime(start);
        request.setEndTime(end);
        return request;
    }

    private static AttendanceRequestDO correctionRequest(Long id, String pid, Long punchId,
                                                         LocalDateTime punchTime, Integer punchType) {
        AttendanceRequestDO request = request(id, "CORRECTION", "PENDING", pid);
        request.setPunchId(punchId);
        request.setPunchTime(punchTime);
        request.setPunchType(punchType);
        return request;
    }

    private static ServiceException assertServiceError(
            cn.iocoder.yudao.framework.common.exception.ErrorCode errorCode,
            org.junit.jupiter.api.function.Executable executable) {
        ServiceException ex = assertThrows(ServiceException.class, executable);
        assertEquals(errorCode.getCode(), ex.getCode());
        return ex;
    }

}
