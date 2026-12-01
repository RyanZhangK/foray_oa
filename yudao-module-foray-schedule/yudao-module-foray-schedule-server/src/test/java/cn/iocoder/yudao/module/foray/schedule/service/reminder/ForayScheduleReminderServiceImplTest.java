package cn.iocoder.yudao.module.foray.schedule.service.reminder;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleReminderCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleReminderMapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayReminderStatusEnum;
import cn.iocoder.yudao.module.foray.schedule.service.schedule.ForaySchedulePermissionService;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ForayScheduleReminderServiceImpl} 纯 Mockito 单测。
 *
 * <p>核心断言只有一条：提醒触发时刻必须 = {@code 截止边界 - 提前分钟}，
 * 其中纯日期的截止边界是「结束日次日 00:00」而不是当日 00:00——
 * 这一条写歪，所有纯日期日程的提醒都会早发一整天。
 *
 * @author foray
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ForayScheduleReminderServiceImplTest {

    private static final Long SCHEDULE_ID = 100L;
    private static final Long REMINDER_ID = 500L;
    private static final Long OWNER_ID = 1L;
    private static final Long PARTICIPANT_ID = 2L;

    @InjectMocks
    private ForayScheduleReminderServiceImpl reminderService;

    @Mock
    private ForayScheduleReminderMapper reminderMapper;

    @Mock
    private ForaySchedulePermissionService permissionService;

    @Mock
    private ForayScheduleMapper scheduleMapper;

    private MockedStatic<SecurityFrameworkUtils> securityUtils;

    @BeforeEach
    void setUp() {
        securityUtils = mockStatic(SecurityFrameworkUtils.class);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(OWNER_ID);
        when(reminderMapper.insert(any(ForayScheduleReminderDO.class))).thenAnswer(invocation -> {
            ForayScheduleReminderDO reminder = invocation.getArgument(0);
            reminder.setId(REMINDER_ID);
            return 1;
        });
        when(reminderMapper.selectPendingList(anyLong())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        securityUtils.close();
    }

    // ==================== rebuildReminder ====================

    @Test
    @DisplayName("rebuildReminder：先 cancelByScheduleId，再建一条 PENDING 提醒")
    void rebuildReminder_cancelsThenCreatesPending() {
        ForayScheduleDO schedule = dateOnlySchedule();

        reminderService.rebuildReminder(schedule);

        var inOrder = org.mockito.Mockito.inOrder(reminderMapper);
        inOrder.verify(reminderMapper).cancelByScheduleId(eq(SCHEDULE_ID), any(LocalDateTime.class));
        inOrder.verify(reminderMapper).insert(any(ForayScheduleReminderDO.class));
        ForayScheduleReminderDO created = captureInsertedReminder();
        assertEquals(SCHEDULE_ID, created.getScheduleId());
        assertEquals(ForayReminderStatusEnum.PENDING.getStatus(), created.getStatus());
        assertEquals(0, created.getRetryCount());
        assertEquals("100_0", created.getSequenceKey());
        // 重建走 createReminderInternal → checkConflict=true（本次记录的现象，见任务输出中的只读观察）；
        // 关键约束是「旧提醒先被取消」，而不是冲突检查与否——取消后不会有 PENDING 记录阻塞重建
        verify(reminderMapper, atLeastOnce()).selectPendingList(SCHEDULE_ID);
    }

    @Test
    @DisplayName("rebuildReminder：纯日期 triggerTime = 次日 00:00（dueBoundary）减 advance")
    void rebuildReminder_dateOnly_triggerIsNextMidnightMinusAdvance() {
        ForayScheduleDO schedule = dateOnlySchedule();

        reminderService.rebuildReminder(schedule);

        // 结束日 2026-03-05 → 截止边界 2026-03-06 00:00；默认提前量为 0
        assertEquals(LocalDateTime.of(2026, 3, 6, 0, 0), captureInsertedReminder().getTriggerTime());
    }

    @Test
    @DisplayName("rebuildReminder：精确时刻的边界就是结束时刻本身")
    void rebuildReminder_exactTime_boundaryIsEndTime() {
        ForayScheduleDO schedule = dateOnlySchedule();
        schedule.setPrecision(ForayTimePrecisionEnum.EXACT_TIME.getValue());
        schedule.setAllDay(false);
        schedule.setStartTime(LocalDateTime.of(2026, 3, 5, 9, 0));
        schedule.setEndTime(LocalDateTime.of(2026, 3, 5, 18, 30));

        reminderService.rebuildReminder(schedule);

        assertEquals(LocalDateTime.of(2026, 3, 5, 18, 30), captureInsertedReminder().getTriggerTime());
    }

    @Test
    @DisplayName("rebuildReminder：schedule 或 id 为空直接跳过，不碰库")
    void rebuildReminder_invalidArguments_skipped() {
        reminderService.rebuildReminder(null);
        ForayScheduleDO noId = dateOnlySchedule();
        noId.setId(null);
        reminderService.rebuildReminder(noId);

        verifyNoInteractions(reminderMapper);
    }

    @Test
    @DisplayName("rebuildReminder：缺少结束时间时先取消旧提醒，但不建新提醒")
    void rebuildReminder_missingEndTime_onlyCancels() {
        ForayScheduleDO schedule = dateOnlySchedule();
        schedule.setEndTime(null);

        reminderService.rebuildReminder(schedule);

        verify(reminderMapper).cancelByScheduleId(eq(SCHEDULE_ID), any(LocalDateTime.class));
        verify(reminderMapper, never()).insert(any(ForayScheduleReminderDO.class));
    }

    @Test
    @DisplayName("getDueBoundaryMillis：空日程 / 无结束时间返回 null")
    void getDueBoundaryMillis_nullCases() {
        assertNull(reminderService.getDueBoundaryMillis(null));
        ForayScheduleDO schedule = dateOnlySchedule();
        schedule.setEndTime(null);
        assertNull(reminderService.getDueBoundaryMillis(schedule));
    }

    // ==================== cancelReminderByScheduleId ====================

    @Test
    @DisplayName("cancelReminderByScheduleId：按日程作废；id 为空直接跳过")
    void cancelReminderByScheduleId() {
        reminderService.cancelReminderByScheduleId(SCHEDULE_ID);
        verify(reminderMapper).cancelByScheduleId(eq(SCHEDULE_ID), any(LocalDateTime.class));

        reminderService.cancelReminderByScheduleId(null);
        verify(reminderMapper, never()).cancelByScheduleId(eq(null), any(LocalDateTime.class));
    }

    // ==================== createReminder ====================

    @Test
    @DisplayName("createReminder：提前 60 分钟 → 触发时刻 = 边界 - 60 分钟，状态 PENDING")
    void createReminder_advanceSubtracted() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        ForayScheduleReminderCreateReqVO reqVO = createReqVO(60);

        Long id = reminderService.createReminder(reqVO);

        assertEquals(REMINDER_ID, id);
        verify(permissionService).validateWrite(schedule, OWNER_ID);
        ForayScheduleReminderDO created = captureInsertedReminder();
        assertEquals(LocalDateTime.of(2026, 3, 5, 23, 0), created.getTriggerTime());
        assertEquals(60, created.getAdvanceMinutes());
        assertEquals(ForayReminderStatusEnum.PENDING.getStatus(), created.getStatus());
    }

    @Test
    @DisplayName("createReminder：无写权限（参与人）抛 SCHEDULE_NO_WRITE_PERMISSION 且不落库")
    void createReminder_noWritePermission_throws() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        doThrow(new ServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION))
                .when(permissionService).validateWrite(schedule, PARTICIPANT_ID);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(PARTICIPANT_ID);

        assertServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION,
                () -> reminderService.createReminder(createReqVO(30)));

        verify(reminderMapper, never()).insert(any(ForayScheduleReminderDO.class));
    }

    @Test
    @DisplayName("createReminder：提前量为负 / 超过 30 天抛 SCHEDULE_REMINDER_ADVANCE_INVALID（不查库）")
    void createReminder_invalidAdvance_throws() {
        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_ADVANCE_INVALID,
                () -> reminderService.createReminder(createReqVO(-1)));
        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_ADVANCE_INVALID,
                () -> reminderService.createReminder(createReqVO(43201)));
        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_ADVANCE_INVALID, () -> {
            ForayScheduleReminderCreateReqVO reqVO = createReqVO(0);
            reqVO.setAdvanceMinutes(null);
            reminderService.createReminder(reqVO);
        });

        verifyNoInteractions(scheduleMapper, reminderMapper);
    }

    @Test
    @DisplayName("createReminder：同日程同提前量已存在 PENDING 提醒抛 SCHEDULE_REMINDER_SEQUENCE_CONFLICT")
    void createReminder_duplicateAdvance_throws() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        ForayScheduleReminderDO existing = new ForayScheduleReminderDO();
        existing.setAdvanceMinutes(60);
        when(reminderMapper.selectPendingList(SCHEDULE_ID)).thenReturn(List.of(existing));

        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_SEQUENCE_CONFLICT,
                () -> reminderService.createReminder(createReqVO(60)));

        verify(reminderMapper, never()).insert(any(ForayScheduleReminderDO.class));
    }

    @Test
    @DisplayName("createReminder：enabled=false 登记一条 CANCELLED 记录，不做冲突检查")
    void createReminder_disabled_recordsCancelled() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        ForayScheduleReminderCreateReqVO reqVO = createReqVO(60);
        reqVO.setEnabled(false);

        reminderService.createReminder(reqVO);

        assertEquals(ForayReminderStatusEnum.CANCELLED.getStatus(), captureInsertedReminder().getStatus());
        verify(reminderMapper, never()).selectPendingList(anyLong());
    }

    @Test
    @DisplayName("createReminder：日程没有截止时间抛 SCHEDULE_TIME_REQUIRED")
    void createReminder_noBoundary_throws() {
        ForayScheduleDO schedule = dateOnlySchedule();
        schedule.setEndTime(null);
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);

        assertServiceException(ErrorCodeConstants.SCHEDULE_TIME_REQUIRED,
                () -> reminderService.createReminder(createReqVO(0)));

        verify(reminderMapper, never()).insert(any(ForayScheduleReminderDO.class));
    }

    // ==================== deleteReminder（双主键） ====================

    @Test
    @DisplayName("deleteReminder：提醒属于该日程时置 status=CANCELLED")
    void deleteReminder_updatesStatus() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        ForayScheduleReminderDO reminder = new ForayScheduleReminderDO();
        reminder.setId(REMINDER_ID);
        reminder.setScheduleId(SCHEDULE_ID);
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(reminder);

        reminderService.deleteReminder(SCHEDULE_ID, REMINDER_ID);

        verify(permissionService).validateWrite(schedule, OWNER_ID);
        ArgumentCaptor<ForayScheduleReminderDO> captor = ArgumentCaptor.forClass(ForayScheduleReminderDO.class);
        verify(reminderMapper).updateById(captor.capture());
        assertEquals(REMINDER_ID, captor.getValue().getId());
        assertEquals(ForayReminderStatusEnum.CANCELLED.getStatus(), captor.getValue().getStatus());
    }

    @Test
    @DisplayName("deleteReminder：提醒不属于该日程 / 不存在都抛 SCHEDULE_REMINDER_NOT_EXISTS，不更新")
    void deleteReminder_wrongSchedule_throws() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        ForayScheduleReminderDO other = new ForayScheduleReminderDO();
        other.setId(REMINDER_ID);
        other.setScheduleId(999L);
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(other);

        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_NOT_EXISTS,
                () -> reminderService.deleteReminder(SCHEDULE_ID, REMINDER_ID));

        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(null);
        assertServiceException(ErrorCodeConstants.SCHEDULE_REMINDER_NOT_EXISTS,
                () -> reminderService.deleteReminder(SCHEDULE_ID, REMINDER_ID));

        verify(reminderMapper, never()).updateById(any(ForayScheduleReminderDO.class));
    }

    @Test
    @DisplayName("deleteReminder：无写权限抛 SCHEDULE_NO_WRITE_PERMISSION，不读提醒不更新")
    void deleteReminder_noPermission_throws() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        doThrow(new ServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION))
                .when(permissionService).validateWrite(schedule, PARTICIPANT_ID);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(PARTICIPANT_ID);

        assertServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION,
                () -> reminderService.deleteReminder(SCHEDULE_ID, REMINDER_ID));

        verify(reminderMapper, never()).selectById(anyLong());
        verify(reminderMapper, never()).updateById(any(ForayScheduleReminderDO.class));
    }

    // ==================== 读 ====================

    @Test
    @DisplayName("getReminder：不存在返回 null 且不查权限；存在时校验读权限")
    void getReminder_nullAndPermissionChecked() {
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(null);
        assertNull(reminderService.getReminder(REMINDER_ID));
        verifyNoInteractions(permissionService);

        ForayScheduleDO schedule = dateOnlySchedule();
        ForayScheduleReminderDO reminder = new ForayScheduleReminderDO();
        reminder.setId(REMINDER_ID);
        reminder.setScheduleId(SCHEDULE_ID);
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(reminder);
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);

        assertEquals(reminder, reminderService.getReminder(REMINDER_ID));
        verify(permissionService).validateRead(schedule, OWNER_ID);
    }

    @Test
    @DisplayName("getReminderListByScheduleId：先校验读权限再查列表")
    void getReminderListByScheduleId_validatesRead() {
        ForayScheduleDO schedule = dateOnlySchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        when(reminderMapper.selectListByScheduleId(SCHEDULE_ID)).thenReturn(List.of());

        assertEquals(List.of(), reminderService.getReminderListByScheduleId(SCHEDULE_ID));
        verify(permissionService).validateRead(schedule, OWNER_ID);
    }

    // ==================== helper ====================

    private static ForayScheduleDO dateOnlySchedule() {
        ForayScheduleDO schedule = new ForayScheduleDO();
        schedule.setId(SCHEDULE_ID);
        schedule.setPrecision(ForayTimePrecisionEnum.DATE_ONLY.getValue());
        schedule.setAllDay(true);
        schedule.setStatus(1);
        schedule.setOwnerUserId(OWNER_ID);
        schedule.setStartTime(LocalDateTime.of(2026, 3, 5, 0, 0));
        schedule.setEndTime(LocalDateTime.of(2026, 3, 5, 23, 59));
        return schedule;
    }

    private static ForayScheduleReminderCreateReqVO createReqVO(Integer advanceMinutes) {
        ForayScheduleReminderCreateReqVO reqVO = new ForayScheduleReminderCreateReqVO();
        reqVO.setScheduleId(SCHEDULE_ID);
        reqVO.setAdvanceMinutes(advanceMinutes);
        return reqVO;
    }

    private ForayScheduleReminderDO captureInsertedReminder() {
        ArgumentCaptor<ForayScheduleReminderDO> captor = ArgumentCaptor.forClass(ForayScheduleReminderDO.class);
        verify(reminderMapper).insert(captor.capture());
        return captor.getValue();
    }

    private static void assertServiceException(cn.iocoder.yudao.framework.common.exception.ErrorCode errorCode,
                                               org.junit.jupiter.api.function.Executable executable) {
        ServiceException exception = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, executable);
        assertEquals(errorCode.getCode(), exception.getCode());
    }

}