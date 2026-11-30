package cn.foray.oa.server.service.schedule;

import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.module.core.business.ForayScheduleStatusEnum;
import cn.foray.oa.server.controller.admin.core.vo.ForaySchedulePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleSaveReqVO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleDO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleGroupDO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleParticipantDO;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.dal.mysql.schedule.ForayScheduleGroupMapper;
import cn.foray.oa.server.dal.mysql.schedule.ForayScheduleMapper;
import cn.foray.oa.server.dal.mysql.schedule.ForayScheduleParticipantMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.SCHEDULE_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.SCHEDULE_GROUP_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.SCHEDULE_TIME_INVALID;

/**
 * Foray 日程 Service 实现。
 *
 * <p>两条容易写错的口径在这里固定住：
 * <ol>
 *   <li><b>状态只有两值</b>：落库只有 1 正常 / 2 已取消；「待进行 / 进行中 / 已结束」由
 *       {@link ForayScheduleStatusEnum#derive} 按开始/结束时间现算，出现在 {@code statusText} 里；</li>
 *   <li><b>时间段重叠</b>：日历按时间窗查日程时要算「跨天日程」，用
 *       {@code start < to AND (end >= from OR end IS NULL)}，不能只按开始时间过滤。</li>
 * </ol>
 *
 * <p>数据可见性：站长 / 维护员看全部；组员看「相关组包含我的组」或「我是参与人」的日程。
 */
@Service
public class ForayScheduleServiceImpl implements ForayScheduleService {

    private static final ZoneId ZONE = ForayDueRule.ZONE;

    @Resource
    private ForayScheduleMapper scheduleMapper;
    @Resource
    private ForayScheduleGroupMapper scheduleGroupMapper;
    @Resource
    private ForayScheduleParticipantMapper scheduleParticipantMapper;
    @Resource
    private ForayProjectMapper projectMapper;
    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createSchedule(ForayScheduleSaveReqVO reqVO, Long userId) {
        dataScopeHelper.requireWritable(userId);
        requireGroupsWritable(reqVO.getGroupDeptIds(), userId);
        validateTime(reqVO);

        ForayScheduleDO schedule = new ForayScheduleDO();
        applyFields(schedule, reqVO);
        schedule.setStatus(reqVO.getStatus() == null
                ? ForayScheduleStatusEnum.DEFAULT.getValue() : reqVO.getStatus());
        scheduleMapper.insert(schedule);

        replaceGroups(schedule.getId(), reqVO.getGroupDeptIds());
        replaceParticipants(schedule.getId(), reqVO.getParticipantUserIds());
        return schedule.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateSchedule(ForayScheduleSaveReqVO reqVO, Long userId) {
        validateScheduleExists(reqVO.getId());
        dataScopeHelper.requireWritable(userId);
        // 与项目 / 事项一致：组员只能改本组相关的日程，也不能把日程挪到自己不属于的组
        requireScheduleWritable(reqVO.getId(), userId);
        requireGroupsWritable(reqVO.getGroupDeptIds(), userId);
        validateTime(reqVO);

        ForayScheduleDO update = new ForayScheduleDO();
        update.setId(reqVO.getId());
        applyFields(update, reqVO);
        if (reqVO.getStatus() != null) {
            update.setStatus(reqVO.getStatus());
        }
        scheduleMapper.updateById(update);

        replaceGroups(reqVO.getId(), reqVO.getGroupDeptIds());
        replaceParticipants(reqVO.getId(), reqVO.getParticipantUserIds());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSchedule(Long id, Long userId) {
        validateScheduleExists(id);
        dataScopeHelper.requireWritable(userId);
        // 与 update 一致：组员只能删本组相关的日程，不能越权删除别组的日程
        requireScheduleWritable(id, userId);
        scheduleMapper.deleteById(id);
        scheduleGroupMapper.deleteByScheduleId(id);
        scheduleParticipantMapper.deleteByScheduleId(id);
    }

    @Override
    public ForayScheduleRespVO getSchedule(Long id, Long userId) {
        ForayScheduleDO schedule = validateScheduleExists(id);
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!canSee(scope, schedule.getId())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        return buildRespList(List.of(schedule)).get(0);
    }

    @Override
    public PageResult<ForayScheduleRespVO> getSchedulePage(ForaySchedulePageReqVO reqVO, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (!scope.isAllGroups()) {
            List<Long> visibleDepts = scope.getDeptFilter();
            if (visibleDepts == null || visibleDepts.isEmpty()) {
                // 一个组都不属于时必须显式返回空页：先按筛选条件把全量查出来再在内存过滤，
                // 会让 total 直接暴露「一共有多少条我看不见的日程」。
                return PageResult.empty();
            }
            reqVO.setVisibleDeptIds(visibleDepts);
            reqVO.setVisibleUserId(userId);
        }
        // 可见性已经下推到 SQL：total 与分页都由数据库算，不能再拿本页条数当 total
        PageResult<ForayScheduleDO> page = scheduleMapper.selectPage(reqVO);
        return new PageResult<>(buildRespList(page.getList()), page.getTotal());
    }

    @Override
    public List<ForayScheduleRespVO> getScheduleListOverlapping(LocalDateTime from, LocalDateTime to, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        List<ForayScheduleDO> list = scheduleMapper.selectListOverlapping(from, to);
        return buildRespList(filterByScope(scope, list));
    }

    // ==================== 内部方法 ====================

    /**
     * 写单条日程前的组权限校验：只有站长跨组可写（维护员虽可见全部组，但跨部门只读，见 plan §6.2），
     * 其余人必须与其中至少一个相关组重合。
     */
    private void requireScheduleWritable(Long scheduleId, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (scope.getRole() != null && scope.getRole().canWriteAllGroups()) {
            return;
        }
        if (!canSee(scope, scheduleId)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 写日程的组归属校验：组员不能把日程挂在自己不属于的组上。
     *
     * <p>团队日程天然会跨组（全体会议），所以这里只要求「至少命中一个自己的组」，
     * 而不是要求全部命中。
     *
     * <p><b>空组别不是「不限组」，而是「没人看得见」</b>：可见性只认「组归属」与「参与人」
     * 两条（见 {@link #canSee}），两样都没有时连创建者自己都打不开这条日程。
     * 实测踩过：不带 groupDeptIds 建出来的日程，创建者 get 报 1100009001。
     * 所以这里拒绝空组别，把选择留给调用方，而不是造一条谁都看不见的记录。
     */
    private void requireGroupsWritable(List<Long> groupDeptIds, Long userId) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        if (groupDeptIds == null || groupDeptIds.isEmpty()) {
            if (scope.isAllGroups()) {
                // 全量可见的人（管理员 / 维护员）本来就能看到任何一条日程，空组别不算隐患
                return;
            }
            throw new ServiceException(SCHEDULE_GROUP_REQUIRED);
        }
        if (scope.isAllGroups()) {
            return;
        }
        boolean hit = groupDeptIds.stream().anyMatch(scope.getDeptIds()::contains);
        if (!hit) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    private void applyFields(ForayScheduleDO schedule, ForayScheduleSaveReqVO reqVO) {
        schedule.setName(reqVO.getName());
        schedule.setStartTime(reqVO.getStartTime());
        schedule.setEndTime(reqVO.getEndTime());
        schedule.setAllDay(Boolean.TRUE.equals(reqVO.getAllDay()));
        schedule.setKind(reqVO.getKind());
        schedule.setLocation(reqVO.getLocation());
        schedule.setProjectId(reqVO.getProjectId());
        schedule.setDescription(reqVO.getDescription());
    }

    private void validateTime(ForayScheduleSaveReqVO reqVO) {
        if (reqVO.getStartTime() != null && reqVO.getEndTime() != null
                && reqVO.getEndTime().isBefore(reqVO.getStartTime())) {
            throw new ServiceException(SCHEDULE_TIME_INVALID);
        }
    }

    /**
     * 组员视角过滤：相关组命中，或本人是参与人。
     */
    private List<ForayScheduleDO> filterByScope(ForayDataScopeHelper.DataScope scope,
                                                List<ForayScheduleDO> list) {
        if (scope.isAllGroups() || list == null || list.isEmpty()) {
            return list == null ? List.of() : list;
        }
        List<Long> scheduleIds = list.stream().map(ForayScheduleDO::getId).toList();
        Set<Long> groupHit = new LinkedHashSet<>();
        for (ForayScheduleGroupDO group : scheduleGroupMapper.selectListByScheduleIds(scheduleIds)) {
            if (scope.getDeptIds().contains(group.getDeptId())) {
                groupHit.add(group.getScheduleId());
            }
        }
        Set<Long> participantHit = new LinkedHashSet<>();
        for (ForayScheduleParticipantDO participant : scheduleParticipantMapper.selectListByScheduleIds(scheduleIds)) {
            if (Objects.equals(participant.getUserId(), scope.getUserId())) {
                participantHit.add(participant.getScheduleId());
            }
        }
        List<ForayScheduleDO> result = new ArrayList<>();
        for (ForayScheduleDO schedule : list) {
            if (groupHit.contains(schedule.getId()) || participantHit.contains(schedule.getId())) {
                result.add(schedule);
            }
        }
        return result;
    }

    private boolean canSee(ForayDataScopeHelper.DataScope scope, Long scheduleId) {
        if (scope.isAllGroups()) {
            return true;
        }
        for (ForayScheduleGroupDO group : scheduleGroupMapper.selectListByScheduleId(scheduleId)) {
            if (scope.getDeptIds().contains(group.getDeptId())) {
                return true;
            }
        }
        for (ForayScheduleParticipantDO participant : scheduleParticipantMapper.selectListByScheduleId(scheduleId)) {
            if (Objects.equals(participant.getUserId(), scope.getUserId())) {
                return true;
            }
        }
        return false;
    }

    private List<ForayScheduleRespVO> buildRespList(List<ForayScheduleDO> schedules) {
        if (schedules == null || schedules.isEmpty()) {
            return List.of();
        }
        Set<Long> scheduleIds = new LinkedHashSet<>();
        Set<Long> projectIds = new LinkedHashSet<>();
        for (ForayScheduleDO schedule : schedules) {
            scheduleIds.add(schedule.getId());
            if (schedule.getProjectId() != null) {
                projectIds.add(schedule.getProjectId());
            }
        }
        Map<Long, String> projectNames = loadProjectNames(projectIds);
        Map<Long, List<Long>> groupMap = new HashMap<>();
        for (ForayScheduleGroupDO group : scheduleGroupMapper.selectListByScheduleIds(scheduleIds)) {
            groupMap.computeIfAbsent(group.getScheduleId(), key -> new ArrayList<>()).add(group.getDeptId());
        }
        Map<Long, List<Long>> participantMap = new HashMap<>();
        for (ForayScheduleParticipantDO participant : scheduleParticipantMapper.selectListByScheduleIds(scheduleIds)) {
            participantMap.computeIfAbsent(participant.getScheduleId(), key -> new ArrayList<>())
                    .add(participant.getUserId());
        }

        long now = System.currentTimeMillis();
        List<ForayScheduleRespVO> result = new ArrayList<>(schedules.size());
        for (ForayScheduleDO schedule : schedules) {
            ForayScheduleRespVO vo = BeanUtils.toBean(schedule, ForayScheduleRespVO.class);
            vo.setProjectName(projectNames.get(schedule.getProjectId()));
            vo.setGroupDeptIds(groupMap.getOrDefault(schedule.getId(), List.of()));
            vo.setParticipantUserIds(participantMap.getOrDefault(schedule.getId(), List.of()));
            vo.setStatusText(ForayScheduleStatusEnum.derive(schedule.getStatus(),
                    toMillis(schedule.getStartTime()), toMillis(schedule.getEndTime()), now));
            result.add(vo);
        }
        return result;
    }

    private static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.atZone(ZONE).toInstant().toEpochMilli();
    }

    private Map<Long, String> loadProjectNames(Collection<Long> projectIds) {
        Map<Long, String> map = new HashMap<>();
        if (projectIds == null || projectIds.isEmpty()) {
            return map;
        }
        for (ForayProjectDO project : projectMapper.selectByIds(projectIds)) {
            map.put(project.getId(), project.getName());
        }
        return map;
    }

    private void replaceGroups(Long scheduleId, List<Long> deptIds) {
        if (deptIds == null) {
            return;
        }
        scheduleGroupMapper.deleteByScheduleId(scheduleId);
        for (Long deptId : new LinkedHashSet<>(deptIds.stream().filter(Objects::nonNull).toList())) {
            ForayScheduleGroupDO group = new ForayScheduleGroupDO();
            group.setScheduleId(scheduleId);
            group.setDeptId(deptId);
            scheduleGroupMapper.insert(group);
        }
    }

    private void replaceParticipants(Long scheduleId, List<Long> userIds) {
        if (userIds == null) {
            return;
        }
        scheduleParticipantMapper.deleteByScheduleId(scheduleId);
        for (Long userId : new LinkedHashSet<>(userIds.stream().filter(Objects::nonNull).toList())) {
            ForayScheduleParticipantDO participant = new ForayScheduleParticipantDO();
            participant.setScheduleId(scheduleId);
            participant.setUserId(userId);
            scheduleParticipantMapper.insert(participant);
        }
    }

    private ForayScheduleDO validateScheduleExists(Long id) {
        if (id == null) {
            throw new ServiceException(SCHEDULE_NOT_EXISTS);
        }
        ForayScheduleDO schedule = scheduleMapper.selectById(id);
        if (schedule == null) {
            throw new ServiceException(SCHEDULE_NOT_EXISTS);
        }
        return schedule;
    }

}