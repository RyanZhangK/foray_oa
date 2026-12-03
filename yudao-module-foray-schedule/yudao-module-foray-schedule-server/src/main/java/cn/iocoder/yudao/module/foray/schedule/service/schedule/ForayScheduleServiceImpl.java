package cn.iocoder.yudao.module.foray.schedule.service.schedule;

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
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.service.reminder.ForayScheduleReminderService;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants;

import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_NAME_TOO_LONG;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_OWNER_REQUIRED;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_PRIORITY_TOO_LONG;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_TIME_RANGE_INVALID;

/**
 * 日程 Service 实现。
 *
 * <p>一次「创建」的完整链路，也是本类的骨架：
 * <ol>
 *   <li>纯函数算时间（{@link ForayScheduleTimeCalculator}）—— 不碰数据库，可单测；</li>
 *   <li>落主表；</li>
 *   <li>落参与人（负责人 + 参与人 + 关注者，去重）；</li>
 *   <li>按截止边界建提醒（{@link ForayScheduleReminderService}）。</li>
 * </ol>
 * 2~4 必须在<b>同一事务</b>里：主表建好了但提醒没建，用户会以为「系统答应提醒我了」。
 *
 * <p>改时间为什么单独一条路径：改期要「作废旧提醒 → 建新提醒」，
 * 中间任何一步失败都必须整体回滚，而且要先对主行加锁（{@code FOR UPDATE}），
 * 否则两个并发改期会各自生成一套提醒，最后一条日程发两条。
 *
 * @author foray
 */
@Service
@Validated
@Slf4j
public class ForayScheduleServiceImpl implements ForayScheduleService {

    private static final int NAME_MAX_LENGTH = 200;

    private static final int PRIORITY_MAX_LENGTH = 16;

    @Resource
    private ForayScheduleMapper scheduleMapper;

    @Resource
    private ForayScheduleParticipantMapper participantMapper;

    @Resource
    private ForayScheduleReminderService reminderService;

    @Resource
    private ForaySchedulePermissionService permissionService;

    // ==================== 写 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createSchedule(ForayScheduleCreateReqVO createReqVO) {
        Long loginUserId = requireLoginUserId();
        validateNameAndPriority(createReqVO.getName(), createReqVO.getPriority());

        ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                createReqVO.getType(), createReqVO.getPrecision(),
                createReqVO.getStartDate(), createReqVO.getStartTime(),
                createReqVO.getEndDate(), createReqVO.getEndTime(),
                createReqVO.getAllDay());

        Long ownerUserId = createReqVO.getOwnerUserId() != null ? createReqVO.getOwnerUserId() : loginUserId;
        List<ForayScheduleCreateReqVO.Participant> participants = normalizeParticipants(
                ownerUserId, createReqVO.getParticipants());

        ForayScheduleDO schedule = new ForayScheduleDO();
        schedule.setType(createReqVO.getType());
        schedule.setName(createReqVO.getName());
        schedule.setDescription(createReqVO.getDescription());
        schedule.setProjectId(createReqVO.getProjectId());
        applyTime(schedule, time);
        schedule.setPrecision(time.precision().getValue());
        schedule.setAllDay(time.allDay());
        schedule.setStatus(ForayScheduleStatusEnum.NORMAL.getValue());
        schedule.setPriority(createReqVO.getPriority());
        schedule.setOwnerUserId(ownerUserId);
        schedule.setSort(createReqVO.getSort() != null ? createReqVO.getSort() : 0);
        scheduleMapper.insert(schedule);

        insertParticipants(schedule.getId(), ownerUserId, participants);
        // 提醒只在事务内建立：主表插入成功但提醒失败时整体回滚，不留「假装会提醒」的脏数据
        reminderService.rebuildReminder(schedule);
        return schedule.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateSchedule(ForayScheduleUpdateReqVO updateReqVO) {
        Long loginUserId = requireLoginUserId();
        ForayScheduleDO existing = requireSchedule(updateReqVO.getId());
        permissionService.validateWrite(existing, loginUserId);
        validateNameAndPriority(updateReqVO.getName(), updateReqVO.getPriority());

        // 时间四件套：全空表示沿用原值；只要给了任何一项，就按「新值 + 原值补齐」重算
        boolean touchTime = updateReqVO.getStartDate() != null || updateReqVO.getStartTime() != null
                || updateReqVO.getEndDate() != null || updateReqVO.getEndTime() != null
                || updateReqVO.getPrecision() != null;

        ForayScheduleDO updateObj = new ForayScheduleDO();
        updateObj.setId(existing.getId());
        updateObj.setType(updateReqVO.getType());
        updateObj.setName(updateReqVO.getName());
        updateObj.setDescription(updateReqVO.getDescription());
        updateObj.setProjectId(updateReqVO.getProjectId());
        updateObj.setPriority(updateReqVO.getPriority());
        if (updateReqVO.getSort() != null) {
            updateObj.setSort(updateReqVO.getSort());
        }

        Long ownerUserId = existing.getOwnerUserId();
        if (updateReqVO.getOwnerUserId() != null) {
            ownerUserId = updateReqVO.getOwnerUserId();
            updateObj.setOwnerUserId(ownerUserId);
        }

        if (touchTime) {
            // 加锁后再算时间：保证「读出来的原值」在写回去之前没被别的请求改掉
            ForayScheduleDO locked = scheduleMapper.selectByIdForUpdate(existing.getId());
            if (locked == null) {
                throw exception(SCHEDULE_NOT_EXISTS);
            }
            ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                    updateReqVO.getType(),
                    updateReqVO.getPrecision() != null ? updateReqVO.getPrecision() : locked.getPrecision(),
                    updateReqVO.getStartDate() != null ? updateReqVO.getStartDate() : locked.getStartTime().toLocalDate(),
                    updateReqVO.getStartTime() != null ? updateReqVO.getStartTime() : locked.getStartTime(),
                    updateReqVO.getEndDate() != null ? updateReqVO.getEndDate() : locked.getEndTime().toLocalDate(),
                    updateReqVO.getEndTime() != null ? updateReqVO.getEndTime() : locked.getEndTime(),
                    updateReqVO.getAllDay() != null ? updateReqVO.getAllDay() : locked.getAllDay());
            applyTime(updateObj, time);
            updateObj.setPrecision(time.precision().getValue());
            updateObj.setAllDay(time.allDay());
        } else if (updateReqVO.getAllDay() != null) {
            updateObj.setAllDay(updateReqVO.getAllDay());
        }
        scheduleMapper.updateById(updateObj);

        if (updateReqVO.getParticipants() != null || !Objects.equals(ownerUserId, existing.getOwnerUserId())) {
            List<ForayScheduleCreateReqVO.Participant> participants = normalizeParticipants(
                    ownerUserId, updateReqVO.getParticipants());
            participantMapper.deleteByScheduleId(existing.getId(), LocalDateTime.now());
            insertParticipants(existing.getId(), ownerUserId, participants);
        }

        if (touchTime) {
            // 时间变了才重建提醒；只改名字不该把提醒重置成「准点提醒」
            ForayScheduleDO latest = scheduleMapper.selectById(existing.getId());
            reminderService.cancelReminderByScheduleId(existing.getId());
            reminderService.rebuildReminder(latest);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateScheduleTime(ForayScheduleTimeUpdateReqVO updateReqVO) {
        Long loginUserId = requireLoginUserId();
        ForayScheduleDO locked = scheduleMapper.selectByIdForUpdate(updateReqVO.getId());
        if (locked == null) {
            throw exception(SCHEDULE_NOT_EXISTS);
        }
        permissionService.validateWrite(locked, loginUserId);

        Integer type = updateReqVO.getType() != null ? updateReqVO.getType() : locked.getType();
        Integer precision = updateReqVO.getPrecision() != null ? updateReqVO.getPrecision() : locked.getPrecision();
        ForayScheduleTimeCalculator.ScheduleTime time = ForayScheduleTimeCalculator.calculate(
                type, precision,
                updateReqVO.getStartDate(), updateReqVO.getStartTime(),
                updateReqVO.getEndDate(), updateReqVO.getEndTime(),
                updateReqVO.getAllDay());

        ForayScheduleDO updateObj = new ForayScheduleDO();
        updateObj.setId(locked.getId());
        updateObj.setType(type);
        applyTime(updateObj, time);
        updateObj.setPrecision(time.precision().getValue());
        updateObj.setAllDay(time.allDay());
        scheduleMapper.updateById(updateObj);

        // 先作废再重建，两步在同一事务里：要么提醒全部换成新时刻，要么一个都不动
        reminderService.cancelReminderByScheduleId(locked.getId());
        ForayScheduleDO latest = scheduleMapper.selectById(locked.getId());
        reminderService.rebuildReminder(latest);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateParticipants(ForayScheduleParticipantUpdateReqVO updateReqVO) {
        Long loginUserId = requireLoginUserId();
        ForayScheduleDO existing = requireSchedule(updateReqVO.getScheduleId());
        permissionService.validateWrite(existing, loginUserId);

        Long ownerUserId = updateReqVO.getOwnerUserId();
        validateOwner(ownerUserId);
        List<ForayScheduleCreateReqVO.Participant> participants = normalizeParticipants(
                ownerUserId, updateReqVO.getParticipants());

        ForayScheduleDO updateObj = new ForayScheduleDO();
        updateObj.setId(existing.getId());
        updateObj.setOwnerUserId(ownerUserId);
        participantMapper.deleteByScheduleId(existing.getId(), LocalDateTime.now());
        insertParticipants(existing.getId(), ownerUserId, participants);
        scheduleMapper.updateById(updateObj);
        // 参与人变更不动提醒：触发时刻没变，收件人在 Job 发送时按最新的参与人行现算（见 ForayScheduleReminderJob）
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelSchedule(Long id, String reason) {
        Long loginUserId = requireLoginUserId();
        ForayScheduleDO existing = requireSchedule(id);
        permissionService.validateWrite(existing, loginUserId);

        ForayScheduleDO updateObj = new ForayScheduleDO();
        updateObj.setId(id);
        updateObj.setStatus(ForayScheduleStatusEnum.CANCELLED.getValue());
        scheduleMapper.updateById(updateObj);
        // 取消 = 不再提醒：提醒记录保留为「已取消」，审计上看得见「曾经有过这条提醒」
        reminderService.cancelReminderByScheduleId(id);
        log.info("[cancelSchedule][日程({}) 被用户({}) 取消，原因：{}]", id, loginUserId, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSchedule(Long id) {
        Long loginUserId = requireLoginUserId();
        ForayScheduleDO existing = requireSchedule(id);
        permissionService.validateWrite(existing, loginUserId);

        reminderService.cancelReminderByScheduleId(id);
        participantMapper.deleteByScheduleId(id, LocalDateTime.now());
        // 逻辑删除：主表行保留，参与人与提醒先清干净，避免「日程没了但提醒还能发」
        scheduleMapper.deleteById(id);
    }

    // ==================== 读 ====================

    @Override
    public ForayScheduleDO getSchedule(Long id) {
        ForayScheduleDO schedule = requireSchedule(id);
        permissionService.validateRead(schedule, requireLoginUserId());
        return schedule;
    }

    @Override
    public List<ForayScheduleDO> getScheduleList(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<ForayScheduleDO> list = scheduleMapper.selectListByIds(ids);
        // RPC 入口不做用户级鉴权（调用方是服务内部），但仍过滤已取消 / 已删除的记录
        return list.stream()
                .filter(item -> ForayScheduleStatusEnum.isEffective(item.getStatus()))
                .toList();
    }

    @Override
    public PageResult<ForayScheduleDO> getSchedulePage(ForaySchedulePageReqVO pageReqVO) {
        Long loginUserId = requireLoginUserId();
        validateRange(pageReqVO.getRangeStart(), pageReqVO.getRangeEnd());

        // 可见性下推 SQL：管理员不过滤，普通用户收敛到「本人负责 / 本人参与」
        Long visibleUserId = pageReqVO.resolveVisibleUserId(loginUserId, permissionService.isAdmin(),
                pageReqVO.getOwnerUserId());
        Integer offset = (pageReqVO.getPageNo() - 1) * pageReqVO.getPageSize();
        List<ForayScheduleDO> list = scheduleMapper.selectPageByVisible(pageReqVO, visibleUserId, offset,
                pageReqVO.getPageSize());
        Long total = scheduleMapper.selectCountByVisible(pageReqVO, visibleUserId);
        return new PageResult<>(list, total);
    }

    @Override
    public List<ForayScheduleDO> getScheduleListByUserAndTimeRange(Long userId, LocalDateTime rangeStart,
                                                                   LocalDateTime rangeEnd) {
        validateRange(rangeStart, rangeEnd);
        Long loginUserId = requireLoginUserId();
        Long targetUserId = userId != null ? userId : loginUserId;
        List<ForayScheduleDO> list = scheduleMapper.selectListByUserAndTimeRange(targetUserId, rangeStart, rangeEnd);
        // 数据隔离：userId 允许指定他人，但「有 query 权限」不等于「能看别人日程的标题」。
        // 与 /list-by-time-range、/summary 保持同一套口径，逐条走 canRead 过滤。
        if (permissionService.isAdmin()) {
            return list;
        }
        return list.stream()
                .filter(item -> permissionService.canRead(item, loginUserId))
                .toList();
    }

    @Override
    public List<ForayScheduleDO> getScheduleListByTimeRange(LocalDateTime rangeStart, LocalDateTime rangeEnd) {
        validateRange(rangeStart, rangeEnd);
        return scheduleMapper.selectListByTimeRange(rangeStart, rangeEnd);
    }

    // ==================== 内部方法 ====================

    /**
     * 把计算好的时间对写进 DO。
     *
     * <p>注意 {@code startTime / endTime} 两列在 POINT 与 PERIOD、纯日期与精确时刻下都<b>一律有值</b>：
     * 重叠查询只有一组列可用，才不会出现「跨天段查不到」这类缺陷。
     */
    private void applyTime(ForayScheduleDO schedule, ForayScheduleTimeCalculator.ScheduleTime time) {
        schedule.setStartTime(time.start());
        schedule.setEndTime(time.end());
    }

    /**
     * 归一参与人：负责人总是第一位（OWNER），其余按用户去重、按加入顺序保留。
     *
     * <p>去重是必须的：重复的参与人行会让提醒发两次，也会让权限判定出现「有两条角色不同」的歧义。
     */
    private List<ForayScheduleCreateReqVO.Participant> normalizeParticipants(
            Long ownerUserId, List<ForayScheduleCreateReqVO.Participant> participants) {
        validateOwner(ownerUserId);
        Map<Long, Integer> roles = new LinkedHashMap<>();
        roles.put(ownerUserId, ForayParticipantRoleEnum.OWNER.getRole());
        if (participants != null) {
            for (ForayScheduleCreateReqVO.Participant participant : participants) {
                if (participant == null || participant.getUserId() == null) {
                    continue;
                }
                // 负责人再次出现时保持 OWNER，不允许被降级成参与人
                if (participant.getUserId().equals(ownerUserId)) {
                    continue;
                }
                ForayScheduleTimeCalculator.validateAssignableRole(participant.getRole());
                roles.put(participant.getUserId(), participant.getRole());
            }
        }
        List<ForayScheduleCreateReqVO.Participant> result = new ArrayList<>(roles.size());
        roles.forEach((userId, role) -> {
            ForayScheduleCreateReqVO.Participant item = new ForayScheduleCreateReqVO.Participant();
            item.setUserId(userId);
            item.setRole(role);
            result.add(item);
        });
        return result;
    }

    private void insertParticipants(Long scheduleId, Long ownerUserId,
                                    List<ForayScheduleCreateReqVO.Participant> participants) {
        for (ForayScheduleCreateReqVO.Participant item : participants) {
            ForayScheduleParticipantDO participant = new ForayScheduleParticipantDO();
            participant.setScheduleId(scheduleId);
            participant.setUserId(item.getUserId());
            participant.setRole(item.getRole());
            // 唯一键辅助列：OWNER 才有 primaryOwner（保证一日程一负责人），userKey 用于逻辑删除后重加
            participant.setPrimaryOwner(ForayParticipantRoleEnum.OWNER.getRole().equals(item.getRole())
                    ? scheduleId : 0L);
            participant.setUserKey(scheduleId + "_" + item.getUserId());
            participantMapper.insert(participant);
        }
    }

    private ForayScheduleDO requireSchedule(Long id) {
        if (id == null) {
            throw exception(SCHEDULE_NOT_EXISTS);
        }
        ForayScheduleDO schedule = scheduleMapper.selectById(id);
        if (schedule == null) {
            throw exception(SCHEDULE_NOT_EXISTS);
        }
        return schedule;
    }

    private void validateOwner(Long ownerUserId) {
        if (ownerUserId == null) {
            throw exception(SCHEDULE_OWNER_REQUIRED);
        }
    }

    private void validateNameAndPriority(String name, String priority) {
        if (name != null && name.length() > NAME_MAX_LENGTH) {
            throw exception(SCHEDULE_NAME_TOO_LONG);
        }
        if (priority != null && priority.length() > PRIORITY_MAX_LENGTH) {
            throw exception(SCHEDULE_PRIORITY_TOO_LONG);
        }
    }

    /**
     * 时间范围校验：允许只给一端（开放式范围），但给了两端就必须有序。
     * 两端都不给视为「不限范围」，由 SQL 的 if 分支自然跳过。
     */
    private void validateRange(LocalDateTime rangeStart, LocalDateTime rangeEnd) {
        if (rangeStart != null && rangeEnd != null && rangeStart.isAfter(rangeEnd)) {
            throw exception(SCHEDULE_TIME_RANGE_INVALID);
        }
    }

    private static Long requireLoginUserId() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw exception(ErrorCodeConstants.SCHEDULE_NOT_LOGIN);
        }
        return userId;
    }

}