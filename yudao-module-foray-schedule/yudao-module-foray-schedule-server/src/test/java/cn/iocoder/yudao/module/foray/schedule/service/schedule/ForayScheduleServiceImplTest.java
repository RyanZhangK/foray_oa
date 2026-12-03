package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForaySchedulePageReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleParticipantUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleTimeUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleParticipantDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.reminder.ForayScheduleReminderService;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ForayScheduleServiceImpl} 纯 Mockito 单测。
 *
 * <p>覆盖口径以「业务不变量」为准，而不是「每个分支点一遍」：
 * <ul>
 *   <li>时间落库口径：纯日期 PERIOD 落 00:00 / 23:59，精确时刻 PERIOD 原样落库，POINT 开始 = 结束；</li>
 *   <li>参与人归一：负责人恒为 OWNER 且在首位、重复用户去重、OWNER 不被降级；</li>
 *   <li>提醒重建时机：创建建一次；只改名字不碰提醒；改时间先加锁再 cancel + rebuild；</li>
 *   <li>越权（IDOR）：非负责人写操作抛 SCHEDULE_NO_WRITE_PERMISSION 且不落库，无读权限抛 SCHEDULE_NO_READ_PERMISSION；</li>
 *   <li>分页可见范围：普通用户 visibleUserId 恒为本人（忽略前端传的 ownerUserId），管理员为 null；</li>
 *   <li>参数校验：时间范围倒挂、未登录。</li>
 * </ul>
 *
 * @author foray
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ForayScheduleServiceImplTest {

    private static final Long SCHEDULE_ID = 100L;
    private static final Long OWNER_ID = 1L;
    private static final Long PARTICIPANT_ID = 2L;
    private static final Long WATCHER_ID = 3L;
    private static final Long STRANGER_ID = 4L;
    private static final Long ADMIN_ID = 9L;
    private static final Long TARGET_OWNER_ID = 7L;

    @InjectMocks
    private ForayScheduleServiceImpl scheduleService;

    @Mock
    private ForayScheduleMapper scheduleMapper;

    @Mock
    private ForayScheduleParticipantMapper participantMapper;

    @Mock
    private ForayScheduleReminderService reminderService;

    @Mock
    private ForaySchedulePermissionService permissionService;

    private MockedStatic<SecurityFrameworkUtils> securityUtils;

    @BeforeEach
    void setUp() {
        securityUtils = mockStatic(SecurityFrameworkUtils.class);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(OWNER_ID);
        when(scheduleMapper.insert(any(ForayScheduleDO.class))).thenAnswer(invocation -> {
            ForayScheduleDO schedule = invocation.getArgument(0);
            schedule.setId(SCHEDULE_ID);
            return 1;
        });
    }

    @AfterEach
    void tearDown() {
        securityUtils.close();
    }

    // ==================== 创建 ====================

    @Test
    @DisplayName("createSchedule：纯日期 PERIOD 落库 00:00 → 23:59，allDay=true，建一次提醒")
    void createSchedule_dateOnlyPeriod_persistsDayBoundary() {
        ForayScheduleCreateReqVO reqVO = createReqVO(ForayScheduleTypeEnum.PERIOD.getType(),
                ForayTimePrecisionEnum.DATE_ONLY.getValue());
        reqVO.setStartDate(LocalDate.of(2026, 3, 1));
        reqVO.setEndDate(LocalDate.of(2026, 3, 3));

        Long id = scheduleService.createSchedule(reqVO);

        assertEquals(SCHEDULE_ID, id);
        ForayScheduleDO saved = captureInsertedSchedule();
        assertEquals(LocalDateTime.of(2026, 3, 1, 0, 0), saved.getStartTime());
        assertEquals(LocalDateTime.of(2026, 3, 3, 23, 59), saved.getEndTime());
        assertEquals(ForayTimePrecisionEnum.DATE_ONLY.getValue(), saved.getPrecision());
        assertEquals(Boolean.TRUE, saved.getAllDay());
        verify(reminderService, times(1)).rebuildReminder(saved);
    }

    @Test
    @DisplayName("createSchedule：精确时刻 PERIOD 按用户填的时刻落库，allDay=false")
    void createSchedule_exactTimePeriod_persistsRawInstants() {
        ForayScheduleCreateReqVO reqVO = createReqVO(ForayScheduleTypeEnum.PERIOD.getType(),
                ForayTimePrecisionEnum.EXACT_TIME.getValue());
        reqVO.setStartDate(LocalDate.of(2026, 3, 1));
        reqVO.setStartTime(LocalDateTime.of(2026, 3, 1, 9, 30));
        reqVO.setEndDate(LocalDate.of(2026, 3, 1));
        reqVO.setEndTime(LocalDateTime.of(2026, 3, 1, 11, 45));

        scheduleService.createSchedule(reqVO);

        ForayScheduleDO saved = captureInsertedSchedule();
        assertEquals(LocalDateTime.of(2026, 3, 1, 9, 30), saved.getStartTime());
        assertEquals(LocalDateTime.of(2026, 3, 1, 11, 45), saved.getEndTime());
        assertEquals(Boolean.FALSE, saved.getAllDay());
    }

    @Test
    @DisplayName("createSchedule：POINT 的结束 = 开始，多传的结束值被忽略")
    void createSchedule_point_endEqualsStart() {
        ForayScheduleCreateReqVO reqVO = createReqVO(ForayScheduleTypeEnum.POINT.getType(),
                ForayTimePrecisionEnum.EXACT_TIME.getValue());
        reqVO.setStartDate(LocalDate.of(2026, 3, 1));
        reqVO.setStartTime(LocalDateTime.of(2026, 3, 1, 14, 0));
        reqVO.setEndDate(LocalDate.of(2026, 3, 5));
        reqVO.setEndTime(LocalDateTime.of(2026, 3, 5, 18, 0));

        scheduleService.createSchedule(reqVO);

        ForayScheduleDO saved = captureInsertedSchedule();
        assertEquals(LocalDateTime.of(2026, 3, 1, 14, 0), saved.getStartTime());
        assertEquals(saved.getStartTime(), saved.getEndTime());
    }

    @Test
    @DisplayName("createSchedule：参与人去重，负责人恒为 OWNER 且首位，重复的 OWNER 不被降级")
    void createSchedule_normalizesParticipants_dedupAndKeepOwnerFirst() {
        ForayScheduleCreateReqVO reqVO = createReqVO(ForayScheduleTypeEnum.POINT.getType(),
                ForayTimePrecisionEnum.EXACT_TIME.getValue());
        reqVO.setStartDate(LocalDate.of(2026, 3, 1));
        reqVO.setStartTime(LocalDateTime.of(2026, 3, 1, 10, 0));
        // 故意把负责人放在参与人里并给「关注者」角色，同时重复同一个参与人
        reqVO.setParticipants(List.of(
                participant(OWNER_ID, ForayParticipantRoleEnum.WATCHER.getRole()),
                participant(PARTICIPANT_ID, ForayParticipantRoleEnum.PARTICIPANT.getRole()),
                participant(PARTICIPANT_ID, ForayParticipantRoleEnum.WATCHER.getRole()),
                participant(WATCHER_ID, ForayParticipantRoleEnum.WATCHER.getRole())));

        scheduleService.createSchedule(reqVO);

        List<ForayScheduleParticipantDO> inserted = captureInsertedParticipants(3);
        assertEquals(3, inserted.size());
        // 首位：负责人 OWNER —— 即使入参给了 WATCHER 也不被降级
        assertEquals(OWNER_ID, inserted.get(0).getUserId());
        assertEquals(ForayParticipantRoleEnum.OWNER.getRole(), inserted.get(0).getRole());
        assertEquals(SCHEDULE_ID, inserted.get(0).getPrimaryOwner());
        assertEquals(SCHEDULE_ID + "_" + OWNER_ID, inserted.get(0).getUserKey());
        // 同一参与人只保留一条（后出现的关注者覆盖前者角色，但不会多出一行）
        assertEquals(1, inserted.stream().filter(item -> PARTICIPANT_ID.equals(item.getUserId())).count());
        assertEquals(WATCHER_ID, inserted.get(2).getUserId());
        // 非负责人没有 primaryOwner
        assertEquals(0L, inserted.get(1).getPrimaryOwner());
    }

    @Test
    @DisplayName("createSchedule：未登录抛 SCHEDULE_NOT_LOGIN 且不落库")
    void createSchedule_notLogin_throws() {
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);
        ForayScheduleCreateReqVO reqVO = createReqVO(ForayScheduleTypeEnum.POINT.getType(),
                ForayTimePrecisionEnum.EXACT_TIME.getValue());
        reqVO.setStartDate(LocalDate.of(2026, 3, 1));
        reqVO.setStartTime(LocalDateTime.of(2026, 3, 1, 10, 0));

        assertServiceException(ErrorCodeConstants.SCHEDULE_NOT_LOGIN, () -> scheduleService.createSchedule(reqVO));

        verifyNoInteractions(scheduleMapper, participantMapper, reminderService);
    }

    // ==================== 更新 ====================

    @Test
    @DisplayName("updateSchedule：只改名字不触碰提醒（不 cancel、不 rebuild、不加行锁）")
    void updateSchedule_nameOnly_doesNotRebuildReminder() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);

        ForayScheduleUpdateReqVO reqVO = new ForayScheduleUpdateReqVO();
        reqVO.setId(SCHEDULE_ID);
        reqVO.setType(ForayScheduleTypeEnum.PERIOD.getType());
        reqVO.setName("改了个名字");
        scheduleService.updateSchedule(reqVO);

        verify(permissionService).validateWrite(existing, OWNER_ID);
        verify(scheduleMapper, never()).selectByIdForUpdate(anyLong());
        verify(reminderService, never()).cancelReminderByScheduleId(anyLong());
        verify(reminderService, never()).rebuildReminder(any());
        ArgumentCaptor<ForayScheduleDO> updateCaptor = ArgumentCaptor.forClass(ForayScheduleDO.class);
        verify(scheduleMapper).updateById(updateCaptor.capture());
        assertEquals("改了个名字", updateCaptor.getValue().getName());
        assertNull(updateCaptor.getValue().getStartTime());
    }

    @Test
    @DisplayName("updateSchedule：改时间时先 selectByIdForUpdate 加锁，再 cancel + rebuild")
    void updateSchedule_touchTime_locksThenCancelAndRebuild() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);
        ForayScheduleDO locked = existingSchedule();
        when(scheduleMapper.selectByIdForUpdate(SCHEDULE_ID)).thenReturn(locked);
        ForayScheduleDO latest = existingSchedule();
        latest.setStartTime(LocalDateTime.of(2026, 4, 1, 0, 0));
        latest.setEndTime(LocalDateTime.of(2026, 4, 10, 23, 59));
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing, latest);

        ForayScheduleUpdateReqVO reqVO = new ForayScheduleUpdateReqVO();
        reqVO.setId(SCHEDULE_ID);
        reqVO.setType(ForayScheduleTypeEnum.PERIOD.getType());
        reqVO.setName("改期");
        reqVO.setStartDate(LocalDate.of(2026, 4, 1));
        scheduleService.updateSchedule(reqVO);

        verify(scheduleMapper).selectByIdForUpdate(SCHEDULE_ID);
        verify(reminderService).cancelReminderByScheduleId(SCHEDULE_ID);
        verify(reminderService).rebuildReminder(latest);
        // 顺序：加锁 → 更新 → 取消旧提醒 → 重建新提醒
        var inOrder = org.mockito.Mockito.inOrder(scheduleMapper, reminderService);
        inOrder.verify(scheduleMapper).selectByIdForUpdate(SCHEDULE_ID);
        inOrder.verify(scheduleMapper).updateById(any(ForayScheduleDO.class));
        inOrder.verify(reminderService).cancelReminderByScheduleId(SCHEDULE_ID);
        inOrder.verify(reminderService).rebuildReminder(latest);
        ArgumentCaptor<ForayScheduleDO> updateCaptor = ArgumentCaptor.forClass(ForayScheduleDO.class);
        verify(scheduleMapper).updateById(updateCaptor.capture());
        // 只给新开始日期、结束日沿用原值（4-10 之后）：纯日期精度下落到 00:00 / 23:59
        assertEquals(LocalDateTime.of(2026, 4, 1, 0, 0), updateCaptor.getValue().getStartTime());
        assertEquals(LocalDateTime.of(2026, 4, 10, 23, 59), updateCaptor.getValue().getEndTime());
    }

    @Test
    @DisplayName("updateSchedule：非负责人（参与人）写操作抛 SCHEDULE_NO_WRITE_PERMISSION 且不落库（IDOR）")
    void updateSchedule_notOwner_throwsAndDoesNotPersist() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);
        doThrow(new ServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION))
                .when(permissionService).validateWrite(existing, PARTICIPANT_ID);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(PARTICIPANT_ID);

        ForayScheduleUpdateReqVO reqVO = new ForayScheduleUpdateReqVO();
        reqVO.setId(SCHEDULE_ID);
        reqVO.setType(ForayScheduleTypeEnum.PERIOD.getType());
        reqVO.setName("越权改名");
        reqVO.setStartDate(LocalDate.of(2026, 4, 1));

        assertServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION,
                () -> scheduleService.updateSchedule(reqVO));

        verify(scheduleMapper, never()).updateById(any(ForayScheduleDO.class));
        verify(scheduleMapper, never()).selectByIdForUpdate(anyLong());
        verifyNoInteractions(reminderService);
    }

    // ==================== 改时间 ====================

    @Test
    @DisplayName("updateScheduleTime：加锁 → 更新 → 取消旧提醒 → 按最新日程重建")
    void updateScheduleTime_rebuildsReminder() {
        ForayScheduleDO locked = existingSchedule();
        when(scheduleMapper.selectByIdForUpdate(SCHEDULE_ID)).thenReturn(locked);
        ForayScheduleDO latest = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(latest);

        ForayScheduleTimeUpdateReqVO reqVO = new ForayScheduleTimeUpdateReqVO();
        reqVO.setId(SCHEDULE_ID);
        reqVO.setStartDate(LocalDate.of(2026, 5, 1));
        reqVO.setEndDate(LocalDate.of(2026, 5, 2));
        scheduleService.updateScheduleTime(reqVO);

        var inOrder = org.mockito.Mockito.inOrder(scheduleMapper, reminderService, permissionService);
        inOrder.verify(scheduleMapper).selectByIdForUpdate(SCHEDULE_ID);
        inOrder.verify(permissionService).validateWrite(locked, OWNER_ID);
        inOrder.verify(scheduleMapper).updateById(any(ForayScheduleDO.class));
        inOrder.verify(reminderService).cancelReminderByScheduleId(SCHEDULE_ID);
        inOrder.verify(reminderService).rebuildReminder(latest);
    }

    @Test
    @DisplayName("updateScheduleTime：日程不存在抛 SCHEDULE_NOT_EXISTS，不碰权限与提醒")
    void updateScheduleTime_notExists_throws() {
        when(scheduleMapper.selectByIdForUpdate(SCHEDULE_ID)).thenReturn(null);

        ForayScheduleTimeUpdateReqVO reqVO = new ForayScheduleTimeUpdateReqVO();
        reqVO.setId(SCHEDULE_ID);
        reqVO.setStartDate(LocalDate.of(2026, 5, 1));

        assertServiceException(ErrorCodeConstants.SCHEDULE_NOT_EXISTS, () -> scheduleService.updateScheduleTime(reqVO));
        verifyNoInteractions(reminderService);
    }

    // ==================== 参与人 ====================

    @Test
    @DisplayName("updateParticipants：先删旧参与人再插入归一后的列表，同步负责人，不动提醒")
    void updateParticipants_replacesAll() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);

        ForayScheduleParticipantUpdateReqVO reqVO = new ForayScheduleParticipantUpdateReqVO();
        reqVO.setScheduleId(SCHEDULE_ID);
        reqVO.setOwnerUserId(TARGET_OWNER_ID);
        reqVO.setParticipants(List.of(
                participant(TARGET_OWNER_ID, ForayParticipantRoleEnum.PARTICIPANT.getRole()),
                participant(PARTICIPANT_ID, ForayParticipantRoleEnum.PARTICIPANT.getRole()),
                participant(PARTICIPANT_ID, ForayParticipantRoleEnum.PARTICIPANT.getRole())));
        scheduleService.updateParticipants(reqVO);

        verify(permissionService).validateWrite(existing, OWNER_ID);
        verify(participantMapper).deleteByScheduleId(eq(SCHEDULE_ID), any(LocalDateTime.class));
        List<ForayScheduleParticipantDO> inserted = captureInsertedParticipants(2);
        assertEquals(2, inserted.size());
        assertEquals(TARGET_OWNER_ID, inserted.get(0).getUserId());
        assertEquals(ForayParticipantRoleEnum.OWNER.getRole(), inserted.get(0).getRole());
        ArgumentCaptor<ForayScheduleDO> updateCaptor = ArgumentCaptor.forClass(ForayScheduleDO.class);
        verify(scheduleMapper).updateById(updateCaptor.capture());
        assertEquals(TARGET_OWNER_ID, updateCaptor.getValue().getOwnerUserId());
        // 参与人变更不重建提醒：触发时刻没变，收件人在发通知时现算
        verifyNoInteractions(reminderService);
    }

    // ==================== 取消 / 删除 ====================

    @Test
    @DisplayName("cancelSchedule：status 置 2（已取消）并取消该日程全部提醒")
    void cancelSchedule_marksCancelledAndCancelsReminder() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);

        scheduleService.cancelSchedule(SCHEDULE_ID, "需求取消");

        ArgumentCaptor<ForayScheduleDO> updateCaptor = ArgumentCaptor.forClass(ForayScheduleDO.class);
        verify(scheduleMapper).updateById(updateCaptor.capture());
        assertEquals(SCHEDULE_ID, updateCaptor.getValue().getId());
        assertEquals(2, updateCaptor.getValue().getStatus());
        verify(reminderService).cancelReminderByScheduleId(SCHEDULE_ID);
        verify(reminderService, never()).rebuildReminder(any());
    }

    @Test
    @DisplayName("deleteSchedule：先取消提醒、再删参与人、最后逻辑删主表")
    void deleteSchedule_orderIsCancelParticipantThenDelete() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);

        scheduleService.deleteSchedule(SCHEDULE_ID);

        var inOrder = org.mockito.Mockito.inOrder(scheduleMapper, participantMapper, reminderService);
        inOrder.verify(reminderService).cancelReminderByScheduleId(SCHEDULE_ID);
        inOrder.verify(participantMapper).deleteByScheduleId(eq(SCHEDULE_ID), any(LocalDateTime.class));
        inOrder.verify(scheduleMapper).deleteById(SCHEDULE_ID);
    }

    @Test
    @DisplayName("deleteSchedule：非负责人抛 SCHEDULE_NO_WRITE_PERMISSION 且一条都不删（IDOR）")
    void deleteSchedule_notOwner_throwsAndDeletesNothing() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);
        doThrow(new ServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION))
                .when(permissionService).validateWrite(existing, STRANGER_ID);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(STRANGER_ID);

        assertServiceException(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION,
                () -> scheduleService.deleteSchedule(SCHEDULE_ID));

        verify(scheduleMapper, never()).deleteById(anyLong());
        verify(participantMapper, never()).deleteByScheduleId(anyLong(), any(LocalDateTime.class));
        verifyNoInteractions(reminderService);
    }

    // ==================== 读 ====================

    @Test
    @DisplayName("getSchedule：无读权限抛 SCHEDULE_NO_READ_PERMISSION")
    void getSchedule_noReadPermission_throws() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);
        doThrow(new ServiceException(ErrorCodeConstants.SCHEDULE_NO_READ_PERMISSION))
                .when(permissionService).validateRead(existing, STRANGER_ID);
        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(STRANGER_ID);

        assertServiceException(ErrorCodeConstants.SCHEDULE_NO_READ_PERMISSION,
                () -> scheduleService.getSchedule(SCHEDULE_ID));
    }

    @Test
    @DisplayName("getSchedule：有读权限时返回原对象")
    void getSchedule_hasReadPermission_returns() {
        ForayScheduleDO existing = existingSchedule();
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(existing);

        assertSame(existing, scheduleService.getSchedule(SCHEDULE_ID));
        verify(permissionService).validateRead(existing, OWNER_ID);
    }

    @Test
    @DisplayName("getSchedulePage：普通用户 visibleUserId 恒为本人，忽略前端传的 ownerUserId（IDOR）")
    void getSchedulePage_normalUser_visibleUserIdIsSelf() {
        when(permissionService.isAdmin()).thenReturn(false);
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        reqVO.setPageNo(2);
        reqVO.setPageSize(10);
        reqVO.setOwnerUserId(TARGET_OWNER_ID); // 试图借参数看别人的
        when(scheduleMapper.selectPageByVisible(eq(reqVO), eq(OWNER_ID), eq(10), eq(10)))
                .thenReturn(List.of(existingSchedule()));
        when(scheduleMapper.selectCountByVisible(reqVO, OWNER_ID)).thenReturn(1L);

        PageResult<ForayScheduleDO> result = scheduleService.getSchedulePage(reqVO);

        assertEquals(1L, result.getTotal());
        verify(scheduleMapper).selectPageByVisible(reqVO, OWNER_ID, 10, 10);
        verify(scheduleMapper).selectCountByVisible(reqVO, OWNER_ID);
    }

    @Test
    @DisplayName("getSchedulePage：管理员 visibleUserId = null（不过滤），mineOnly 时收敛到本人")
    void getSchedulePage_admin_visibleUserIdIsNull() {
        when(permissionService.isAdmin()).thenReturn(true);
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        when(scheduleMapper.selectPageByVisible(eq(reqVO), isNull(), eq(0), eq(10))).thenReturn(List.of());
        when(scheduleMapper.selectCountByVisible(reqVO, null)).thenReturn(0L);

        scheduleService.getSchedulePage(reqVO);

        verify(scheduleMapper).selectPageByVisible(reqVO, null, 0, 10);
        verify(scheduleMapper).selectCountByVisible(reqVO, null);
    }

    @Test
    @DisplayName("getSchedulePage：时间范围倒挂抛 SCHEDULE_TIME_RANGE_INVALID，不查库")
    void getSchedulePage_invertedRange_throws() {
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        reqVO.setRangeStart(LocalDateTime.of(2026, 3, 31, 0, 0));
        reqVO.setRangeEnd(LocalDateTime.of(2026, 3, 1, 0, 0));

        assertServiceException(ErrorCodeConstants.SCHEDULE_TIME_RANGE_INVALID,
                () -> scheduleService.getSchedulePage(reqVO));

        verifyNoInteractions(scheduleMapper);
    }

    @Test
    @DisplayName("getScheduleListByUserAndTimeRange：普通用户查他人时只保留自己可读的日程（防越权读取）")
    void getScheduleListByUserAndTimeRange_normalUser_filtersUnreadable() {
        LocalDateTime start = LocalDateTime.of(2026, 3, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 3, 31, 23, 59);
        ForayScheduleDO mine = existingSchedule();
        ForayScheduleDO othersPrivate = existingSchedule();
        othersPrivate.setId(88L);
        othersPrivate.setName("别人的私密日程");
        when(scheduleMapper.selectListByUserAndTimeRange(TARGET_OWNER_ID, start, end))
                .thenReturn(List.of(mine, othersPrivate));
        when(permissionService.isAdmin()).thenReturn(false);
        when(permissionService.canRead(mine, OWNER_ID)).thenReturn(true);
        when(permissionService.canRead(othersPrivate, OWNER_ID)).thenReturn(false);

        List<ForayScheduleDO> result = scheduleService.getScheduleListByUserAndTimeRange(TARGET_OWNER_ID, start, end);

        // 关键断言：别人的私密日程不能通过「指定 userId」这条路径漏出来
        assertEquals(1, result.size());
        assertSame(mine, result.get(0));
        verify(permissionService, never()).validateRead(any(), any());
    }

    @Test
    @DisplayName("getScheduleListByUserAndTimeRange：管理员查他人时不做过滤，全量返回")
    void getScheduleListByUserAndTimeRange_admin_noFilter() {
        LocalDateTime start = LocalDateTime.of(2026, 3, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 3, 31, 23, 59);
        ForayScheduleDO othersPrivate = existingSchedule();
        othersPrivate.setId(88L);
        when(scheduleMapper.selectListByUserAndTimeRange(TARGET_OWNER_ID, start, end))
                .thenReturn(List.of(othersPrivate));
        when(permissionService.isAdmin()).thenReturn(true);

        List<ForayScheduleDO> result = scheduleService.getScheduleListByUserAndTimeRange(TARGET_OWNER_ID, start, end);

        assertEquals(1, result.size());
        verify(permissionService, never()).canRead(any(), any());
    }

    @Test
    @DisplayName("getScheduleListByTimeRange：未登录抛 SCHEDULE_NOT_LOGIN / 倒挂抛 RANGE_INVALID")
    void rangeQueries_validate() {
        assertServiceException(ErrorCodeConstants.SCHEDULE_TIME_RANGE_INVALID,
                () -> scheduleService.getScheduleListByTimeRange(LocalDateTime.of(2026, 3, 2, 0, 0),
                        LocalDateTime.of(2026, 3, 1, 0, 0)));

        securityUtils.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);
        assertServiceException(ErrorCodeConstants.SCHEDULE_NOT_LOGIN,
                () -> scheduleService.getScheduleListByUserAndTimeRange(null,
                        LocalDateTime.of(2026, 3, 1, 0, 0), LocalDateTime.of(2026, 3, 2, 0, 0)));
        verifyNoInteractions(scheduleMapper);
    }

    @Test
    @DisplayName("getScheduleList：RPC 入口过滤已取消的日程")
    void getScheduleList_filtersCancelled() {
        ForayScheduleDO normal = existingSchedule();
        ForayScheduleDO cancelled = existingSchedule();
        cancelled.setStatus(2);
        when(scheduleMapper.selectListByIds(List.of(SCHEDULE_ID))).thenReturn(List.of(normal, cancelled));

        List<ForayScheduleDO> result = scheduleService.getScheduleList(List.of(SCHEDULE_ID));

        assertEquals(1, result.size());
        assertSame(normal, result.get(0));
        assertTrue(scheduleService.getScheduleList(List.of()).isEmpty());
    }

    // ==================== helper ====================

    private static ForayScheduleCreateReqVO createReqVO(Integer type, Integer precision) {
        ForayScheduleCreateReqVO reqVO = new ForayScheduleCreateReqVO();
        reqVO.setName("需求评审");
        reqVO.setType(type);
        reqVO.setPrecision(precision);
        return reqVO;
    }

    private static ForayScheduleCreateReqVO.Participant participant(Long userId, Integer role) {
        ForayScheduleCreateReqVO.Participant participant = new ForayScheduleCreateReqVO.Participant();
        participant.setUserId(userId);
        participant.setRole(role);
        return participant;
    }

    private static ForayScheduleDO existingSchedule() {
        ForayScheduleDO schedule = new ForayScheduleDO();
        schedule.setId(SCHEDULE_ID);
        schedule.setType(ForayScheduleTypeEnum.PERIOD.getType());
        schedule.setName("原日程");
        schedule.setPrecision(ForayTimePrecisionEnum.DATE_ONLY.getValue());
        schedule.setAllDay(true);
        schedule.setStatus(1);
        schedule.setOwnerUserId(OWNER_ID);
        schedule.setStartTime(LocalDateTime.of(2026, 3, 1, 0, 0));
        // 结束日刻意晚于任何「新开始日期」，避免改期用例撞上结束日早于开始日的校验
        schedule.setEndTime(LocalDateTime.of(2026, 4, 10, 23, 59));
        return schedule;
    }

    private ForayScheduleDO captureInsertedSchedule() {
        ArgumentCaptor<ForayScheduleDO> captor = ArgumentCaptor.forClass(ForayScheduleDO.class);
        verify(scheduleMapper).insert(captor.capture());
        return captor.getValue();
    }

    private List<ForayScheduleParticipantDO> captureInsertedParticipants(int expectedCount) {
        ArgumentCaptor<ForayScheduleParticipantDO> captor =
                ArgumentCaptor.forClass(ForayScheduleParticipantDO.class);
        verify(participantMapper, times(expectedCount)).insert(captor.capture());
        return captor.getAllValues();
    }

    private static void assertServiceException(cn.iocoder.yudao.framework.common.exception.ErrorCode errorCode,
                                               org.junit.jupiter.api.function.Executable executable) {
        ServiceException exception = assertThrows(ServiceException.class, executable);
        assertEquals(errorCode.getCode(), exception.getCode());
    }

}