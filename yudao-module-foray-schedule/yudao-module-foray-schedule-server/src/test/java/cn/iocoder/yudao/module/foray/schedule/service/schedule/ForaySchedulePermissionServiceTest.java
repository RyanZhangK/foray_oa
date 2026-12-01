package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForaySchedulePageReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 资源级权限单测（IDOR 回归）。
 *
 * <p>用纯 Mockito 而不是起 Spring 容器：权限判定本身是「角色 → 布尔」的查表，
 * 真正的风险点在于「有没有在某个入口忘记调用它」，那部分由 Service 层用例覆盖。
 *
 * @author foray
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ForaySchedulePermissionServiceTest {

    private static final Long SCHEDULE_ID = 100L;
    private static final Long OWNER_ID = 1L;
    private static final Long PARTICIPANT_ID = 2L;
    private static final Long WATCHER_ID = 3L;
    private static final Long STRANGER_ID = 4L;
    private static final Long ADMIN_ID = 9L;

    @InjectMocks
    private ForaySchedulePermissionService permissionService;

    @Mock
    private ForayScheduleParticipantMapper participantMapper;

    @Mock
    private ForayScheduleAdminChecker adminChecker;

    private static ForayScheduleDO schedule(Long ownerUserId) {
        ForayScheduleDO schedule = new ForayScheduleDO();
        schedule.setId(SCHEDULE_ID);
        schedule.setOwnerUserId(ownerUserId);
        return schedule;
    }

    private void mockRole(Long userId, Integer role) {
        when(participantMapper.selectRole(SCHEDULE_ID, userId)).thenReturn(role);
    }

    @Test
    @DisplayName("负责人：可读可写")
    void ownerCanReadAndWrite() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        mockRole(OWNER_ID, ForayParticipantRoleEnum.OWNER.getRole());
        assertTrue(permissionService.canRead(schedule(OWNER_ID), OWNER_ID));
        assertTrue(permissionService.canWrite(schedule(OWNER_ID), OWNER_ID));
    }

    @Test
    @DisplayName("参与人：可读不可写（改日程必须找负责人）")
    void participantCanReadOnly() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        mockRole(PARTICIPANT_ID, ForayParticipantRoleEnum.PARTICIPANT.getRole());
        ForayScheduleDO schedule = schedule(OWNER_ID);
        assertTrue(permissionService.canRead(schedule, PARTICIPANT_ID));
        assertFalse(permissionService.canWrite(schedule, PARTICIPANT_ID));
        ServiceException ex = assertThrows(ServiceException.class,
                () -> permissionService.validateWrite(schedule, PARTICIPANT_ID));
        assertEquals(ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("关注者：不可读也不可写（不能靠'关注'绕过可见性）")
    void watcherCanNeitherReadNorWrite() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        mockRole(WATCHER_ID, ForayParticipantRoleEnum.WATCHER.getRole());
        ForayScheduleDO schedule = schedule(OWNER_ID);
        assertFalse(permissionService.canRead(schedule, WATCHER_ID));
        assertFalse(permissionService.canWrite(schedule, WATCHER_ID));
        ServiceException ex = assertThrows(ServiceException.class,
                () -> permissionService.validateRead(schedule, WATCHER_ID));
        assertEquals(ErrorCodeConstants.SCHEDULE_NO_READ_PERMISSION.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("无关用户：不可读不可写，且不会因为 ownerUserId 为空而放行")
    void strangerIsRejected() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        mockRole(STRANGER_ID, null);
        ForayScheduleDO schedule = schedule(OWNER_ID);
        assertFalse(permissionService.canRead(schedule, STRANGER_ID));
        assertFalse(permissionService.canWrite(schedule, STRANGER_ID));
        // 脏数据场景：主表负责人列丢了
        assertFalse(permissionService.canRead(schedule(null), STRANGER_ID));
        assertFalse(permissionService.canRead(schedule(null), null));
    }

    @Test
    @DisplayName("管理员：可读可写，且不受参与人记录限制")
    void adminBypassesParticipantCheck() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(true);
        ForayScheduleDO schedule = schedule(OWNER_ID);
        assertTrue(permissionService.canRead(schedule, ADMIN_ID));
        assertTrue(permissionService.canWrite(schedule, ADMIN_ID));
    }

    @Test
    @DisplayName("参与人行缺失时用主表 ownerUserId 兜底（迁移数据可读）")
    void fallbackToOwnerColumn() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        mockRole(OWNER_ID, null);
        ForayScheduleDO schedule = schedule(OWNER_ID);
        assertTrue(permissionService.canRead(schedule, OWNER_ID));
        assertTrue(permissionService.canWrite(schedule, OWNER_ID));
    }

    @Test
    @DisplayName("日程为空：一律拒绝（不能 NPE，也不能放行）")
    void nullScheduleRejected() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(true);
        assertFalse(permissionService.canRead(null, OWNER_ID));
        assertFalse(permissionService.canWrite(null, OWNER_ID));
    }

    @Test
    @DisplayName("角色查询对空入参短路，不打库")
    void roleShortCircuit() {
        assertNull(permissionService.getRole(null, OWNER_ID));
        assertNull(permissionService.getRole(SCHEDULE_ID, null));
    }

    // ==================== 分页可见范围下推（列表 IDOR） ====================

    @Test
    @DisplayName("普通用户分页：忽略前端传来的 ownerUserId，恒定收敛到本人")
    void pageVisibleUserIgnoresForeignOwnerId() {
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        reqVO.setOwnerUserId(STRANGER_ID);
        // 非管理员即使显式指定别人的 userId，也必须被改写成当前用户
        assertEquals(OWNER_ID, reqVO.resolveVisibleUserId(OWNER_ID, false, STRANGER_ID));
        assertEquals(OWNER_ID, reqVO.resolveVisibleUserId(OWNER_ID, false, null));
    }

    @Test
    @DisplayName("管理员分页：默认看全部，可显式按负责人过滤")
    void pageVisibleUserForAdmin() {
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        assertNull(reqVO.resolveVisibleUserId(ADMIN_ID, true, null));
        assertEquals(OWNER_ID, reqVO.resolveVisibleUserId(ADMIN_ID, true, OWNER_ID));
    }

    @Test
    @DisplayName("mineOnly 优先级最高：管理员也只能看到自己的")
    void pageMineOnlyWins() {
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        reqVO.setMineOnly(true);
        reqVO.setOwnerUserId(OWNER_ID);
        assertEquals(ADMIN_ID, reqVO.resolveVisibleUserId(ADMIN_ID, true, OWNER_ID));
    }

    @Test
    @DisplayName("未登录（userId 为空）时不构造出 '无需过滤' 的入参")
    void pageWithoutLoginUser() {
        ForaySchedulePageReqVO reqVO = new ForaySchedulePageReqVO();
        assertNull(reqVO.resolveVisibleUserId(null, true, null));
    }

    @Test
    @DisplayName("ownerUserId 与角色查询使用同一日程编号，避免跨日程串查")
    void roleLookupKeyedBySchedule() {
        when(adminChecker.isCurrentUserAdmin()).thenReturn(false);
        when(participantMapper.selectRole(anyLong(), any())).thenReturn(null);
        when(participantMapper.selectRole(eq(SCHEDULE_ID), eq(OWNER_ID)))
                .thenReturn(ForayParticipantRoleEnum.OWNER.getRole());
        assertTrue(permissionService.canWrite(schedule(OWNER_ID), OWNER_ID));
    }

}