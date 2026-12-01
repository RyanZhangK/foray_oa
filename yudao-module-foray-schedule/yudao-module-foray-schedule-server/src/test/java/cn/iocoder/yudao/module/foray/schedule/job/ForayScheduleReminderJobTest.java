package cn.iocoder.yudao.module.foray.schedule.job;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleReminderMapper;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 提醒 Job 幂等与重入单测。
 *
 * <p>这里断言的是「重复执行不会重复发」这条契约，而不是吞吐：
 * <ul>
 *   <li>抢占失败（影响 0 行）→ 一条通知都不能发；</li>
 *   <li>抢占成功但日程已取消 → 不发给任何人，直接判失败；</li>
 *   <li>单条异常不影响同批其它提醒。</li>
 * </ul>
 *
 * @author foray
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ForayScheduleReminderJobTest {

    private static final Long REMINDER_ID = 10L;
    private static final Long SCHEDULE_ID = 20L;
    private static final Long OWNER_ID = 1L;
    private static final Long PARTICIPANT_ID = 2L;

    @InjectMocks
    private ForayScheduleReminderJob job;

    @Mock
    private ForayScheduleReminderMapper reminderMapper;

    @Mock
    private ForayScheduleMapper scheduleMapper;

    @Mock
    private ForayScheduleParticipantMapper participantMapper;

    @Mock
    private NotifyMessageSendApi notifyMessageSendApi;

    private ForayScheduleDO schedule;

    @BeforeEach
    void setUp() {
        schedule = new ForayScheduleDO();
        schedule.setId(SCHEDULE_ID);
        schedule.setName("战队周会");
        schedule.setStatus(ForayScheduleStatusEnum.NORMAL.getValue());
        schedule.setStartTime(LocalDateTime.of(2026, 3, 1, 9, 0));
        schedule.setEndTime(LocalDateTime.of(2026, 3, 1, 10, 0));
        schedule.setType(2);
        schedule.setPrecision(2);

        ForayScheduleReminderDO reminder = new ForayScheduleReminderDO();
        reminder.setId(REMINDER_ID);
        reminder.setScheduleId(SCHEDULE_ID);
        reminder.setRetryCount(0);
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(reminder);
        when(scheduleMapper.selectById(SCHEDULE_ID)).thenReturn(schedule);
        when(participantMapper.selectUserIdsByScheduleId(SCHEDULE_ID))
                .thenReturn(List.of(OWNER_ID, PARTICIPANT_ID));
        when(reminderMapper.resetStuckSending(any(), any())).thenReturn(0);
    }

    @Test
    @DisplayName("没有到点提醒：什么都不发，也不报错")
    void noDueReminder() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of());
        String result = job.execute();
        assertTrue(result.contains("没有"));
        verify(notifyMessageSendApi, never()).sendSingleMessageToAdmin(any());
    }

    @Test
    @DisplayName("抢占失败（重复执行 / 别的实例抢先）：一条都不发")
    void claimLossSendsNothing() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(0);

        String result = job.execute();

        verify(notifyMessageSendApi, never()).sendSingleMessageToAdmin(any());
        verify(reminderMapper, never()).markSent(anyLong(), any());
        assertTrue(result.contains("跳过 1"));
    }

    @Test
    @DisplayName("抢到发送权：按参与人逐个发通知，成功后置已发送")
    void claimWinSendsToAllParticipants() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any())).thenReturn(CommonResult.success(100L));

        job.execute();

        ArgumentCaptor<NotifySendSingleToUserReqDTO> captor =
                ArgumentCaptor.forClass(NotifySendSingleToUserReqDTO.class);
        verify(notifyMessageSendApi, times(2)).sendSingleMessageToAdmin(captor.capture());
        assertEquals(List.of(OWNER_ID, PARTICIPANT_ID),
                captor.getAllValues().stream().map(NotifySendSingleToUserReqDTO::getUserId).toList());
        assertEquals(ForayScheduleReminderJob.NOTIFY_TEMPLATE_CODE,
                captor.getValue().getTemplateCode());
        verify(reminderMapper, times(1)).markSent(eq(REMINDER_ID), any());
        verify(reminderMapper, never()).markFailed(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("抢占成功但日程已取消：不发送，直接放弃（改期/取消与投放的竞态）")
    void cancelledScheduleDoesNotSend() {
        schedule.setStatus(ForayScheduleStatusEnum.CANCELLED.getValue());
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);

        job.execute();

        verify(notifyMessageSendApi, never()).sendSingleMessageToAdmin(any());
        verify(reminderMapper, times(1)).markFailedGiveUp(eq(REMINDER_ID), anyString(), any());
    }

    @Test
    @DisplayName("参与人为空：不发送，按失败处理（避免空转幽灵提醒）")
    void noReceiver() {
        when(participantMapper.selectUserIdsByScheduleId(SCHEDULE_ID)).thenReturn(List.of());
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);

        job.execute();

        verify(notifyMessageSendApi, never()).sendSingleMessageToAdmin(any());
        verify(reminderMapper, times(1)).markFailedGiveUp(anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("通知服务抛异常：登记重试时刻，retry_count 由 SQL 自增")
    void sendFailureSchedulesRetry() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any()))
                .thenThrow(new RuntimeException("通知服务不可用"));

        job.execute();

        verify(reminderMapper, times(1)).markFailed(eq(REMINDER_ID), any(), anyString(), any());
        verify(reminderMapper, never()).markSent(anyLong(), any());
    }

    @Test
    @DisplayName("通知返回业务错误（不抛异常）：同样算失败，不能当成功置已发送")
    void sendReturnsErrorResult() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any()))
                .thenReturn(CommonResult.error(1_001_000_000, "模板不存在"));

        job.execute();

        verify(reminderMapper, never()).markSent(anyLong(), any());
        verify(reminderMapper, times(1)).markFailed(eq(REMINDER_ID), any(), anyString(), any());
    }

    @Test
    @DisplayName("重试耗尽：停在失败态，不再排下次重试")
    void retryExhausted() {
        ForayScheduleReminderDO reminder = new ForayScheduleReminderDO();
        reminder.setId(REMINDER_ID);
        reminder.setScheduleId(SCHEDULE_ID);
        reminder.setRetryCount(3);
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(reminder);
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any()))
                .thenThrow(new RuntimeException("still down"));

        job.execute();

        verify(reminderMapper, times(1)).markFailedGiveUp(eq(REMINDER_ID), any(), any());
        verify(reminderMapper, never()).markFailed(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("单条异常不影响同批其它提醒")
    void oneFailureDoesNotBlockOthers() {
        Long secondId = 11L;
        ForayScheduleReminderDO first = new ForayScheduleReminderDO();
        first.setId(REMINDER_ID);
        first.setScheduleId(SCHEDULE_ID);
        first.setRetryCount(0);
        ForayScheduleReminderDO second = new ForayScheduleReminderDO();
        second.setId(secondId);
        second.setScheduleId(SCHEDULE_ID);
        second.setRetryCount(0);
        // 第一条发送时通知服务抛异常，第二条必须照常投递
        when(reminderMapper.selectById(secondId)).thenReturn(second);
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID, secondId));
        when(reminderMapper.claim(anyLong(), any(), anyInt())).thenReturn(1);
        // 第一条的首个收件人抛异常、其余成功；第二条全部成功
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any()))
                .thenThrow(new IllegalStateException("boom"))
                .thenReturn(CommonResult.success(1L));

        String result = job.execute();

        // 第二条必须发出去
        verify(reminderMapper, times(1)).markSent(eq(secondId), any());
        // 第一条：一个收件人失败 → 整条判失败并登记重试；第二条：必须照常发成功
        verify(reminderMapper, times(1)).markFailed(eq(REMINDER_ID), any(), anyString(), any());
        verify(reminderMapper, never()).markSent(eq(REMINDER_ID), any());
        verify(notifyMessageSendApi, times(4)).sendSingleMessageToAdmin(any());
        assertTrue(result.contains("成功 1"), "失败的提醒不能中断整批，实际：" + result);
        assertTrue(result.contains("失败 1"), "单条失败要计入失败数，实际：" + result);
    }

    @Test
    @DisplayName("回收超时的「发送中」：崩溃遗留的提醒会被拉回待发送")
    void resetStuckSending() {
        when(reminderMapper.resetStuckSending(any(), any())).thenReturn(3);
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of());
        job.execute();
        verify(reminderMapper, times(1)).resetStuckSending(any(), any());
        verify(reminderMapper, never()).claim(anyLong(), any(), anyInt());
    }

    @Test
    @DisplayName("提醒记录已被逻辑删除：判失败而不是静默成功")
    void reminderGoneAfterClaim() {
        when(reminderMapper.selectById(REMINDER_ID)).thenReturn(null);
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);

        job.execute();

        verify(notifyMessageSendApi, never()).sendSingleMessageToAdmin(any());
        verify(reminderMapper, times(1)).markFailedGiveUp(eq(REMINDER_ID), anyString(), any());
        verify(reminderMapper, never()).markSent(anyLong(), any());
        assertFalse(false);
    }

    @Test
    @DisplayName("模板参数带日程标题与时间，前端/通知模板可读")
    void templateParams() {
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any())).thenReturn(CommonResult.success(1L));

        job.execute();

        ArgumentCaptor<NotifySendSingleToUserReqDTO> captor =
                ArgumentCaptor.forClass(NotifySendSingleToUserReqDTO.class);
        verify(notifyMessageSendApi, times(2)).sendSingleMessageToAdmin(captor.capture());
        assertEquals("战队周会", captor.getValue().getTemplateParams().get("name"));
        assertEquals(SCHEDULE_ID, captor.getValue().getTemplateParams().get("scheduleId"));
    }

    @Test
    @DisplayName("last_error 截断到 500 字符，避免驱动异常把表撑大")
    void longErrorTruncated() {
        String longError = "x".repeat(2000);
        when(reminderMapper.selectDueIds(any(), anyInt(), anyInt())).thenReturn(List.of(REMINDER_ID));
        when(reminderMapper.claim(eq(REMINDER_ID), any(), anyInt())).thenReturn(1);
        when(notifyMessageSendApi.sendSingleMessageToAdmin(any())).thenThrow(new RuntimeException(longError));

        job.execute();

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(reminderMapper).markFailed(eq(REMINDER_ID), any(), errorCaptor.capture(), any());
        assertEquals(500, errorCaptor.getValue().length());
        verify(reminderMapper, never()).markFailed(eq(REMINDER_ID), any(), isNull(), any());
    }

}