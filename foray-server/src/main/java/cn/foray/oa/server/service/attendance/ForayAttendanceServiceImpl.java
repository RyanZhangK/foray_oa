package cn.foray.oa.server.service.attendance;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.module.attendance.business.ForayAttendanceDayRow;
import cn.foray.oa.module.attendance.business.ForayAttendanceDutyModeEnum;
import cn.foray.oa.module.attendance.business.ForayAttendancePunchRow;
import cn.foray.oa.module.attendance.business.ForayAttendanceWeekSummary;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceDayRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceLeaveSaveReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendancePunchRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayAttendanceWeekRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutyRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutySaveReqVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayTeamWeekRespVO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceDutyPersonDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceLeaveDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendancePunchDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceWeekDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceDutyMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceDutyPersonMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceLeaveMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendancePunchMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceWeekMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_ALREADY_CHECKED_IN;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_DUTY_MODE_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_DUTY_NOT_EXISTS;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_DUTY_PERSON_REQUIRED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_DUTY_USER_DUPLICATED;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_DUTY_USER_NOT_IN_TEAM;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_LEAVE_DATE_OUT_OF_RANGE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_LEAVE_KIND_INVALID;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_NOT_CHECKED_IN;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.ATTENDANCE_USER_NOT_IN_SCOPE;
import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;

/**
 * Foray 考勤 Service 实现。
 *
 * <p>这个类只做四件「有副作用」的事：写打卡、读打卡、写请假、写值日。
 * 所有「时长是多少、达标不达标」都交给 {@code ForayAttendanceCalculator}——
 * 服务层一旦自己动手算时长，就又会出现「页面一套、Job 一套」的错账。
 *
 * <p>几条贯穿全类的决定：
 * <ul>
 *   <li><b>时刻一律取服务端</b>：{@code LocalDateTime.now(ZONE)}，请求体里的时刻字段不采信，
 *       否则任何人都能报出一个 12 小时的「签到签退」；</li>
 *   <li><b>区间左闭右开</b>：打卡按 {@code check_in_at}、请假按 {@code leave_date}，
 *       周一 00:00 只属于本周，不会同时进上周账；</li>
 *   <li><b>读的范围校验只有一个出处</b>：{@link ForayDataScopeHelper#canViewDept} 判「能不能看」，
 *       跨组一律 1100009001，不退化成「返回空列表」。</li>
 * </ul>
 */
@Slf4j
@Service
public class ForayAttendanceServiceImpl implements ForayAttendanceService {

    /**
     * 北京时间。考勤周的一切日期分界都以它为准（plan.md 第 2 节）。
     */
    private static final ZoneId ZONE = ZoneId.of(ForayAttendanceCalculator.ZONE_ID);

    /**
     * 请假类型的合法取值：1 事假 / 2 病假 / 3 公出 / 4 其他。
     */
    private static final Set<Integer> LEAVE_KINDS = Set.of(1, 2, 3, 4);

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    @Resource
    private ForayAttendanceWeekMapper weekMapper;

    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;

    @Resource
    private ForayAttendanceDutyMapper dutyMapper;

    @Resource
    private ForayAttendanceDutyPersonMapper dutyPersonMapper;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private AdminUserService adminUserService;

    // ============================== 打卡 ==============================

    @Override
    public ForayAttendancePunchRespVO checkIn(Long userId, String remark) {
        ForayAttendancePunchDO open = punchMapper.selectLatestOpen(userId);
        if (open != null) {
            // 不自动帮人签退：忘签退本身就是需要被看见的异常（用户拍板的严格口径）
            throw new ServiceException(ATTENDANCE_ALREADY_CHECKED_IN);
        }
        ForayAttendancePunchDO punch = new ForayAttendancePunchDO();
        punch.setUserId(userId);
        punch.setCheckInAt(LocalDateTime.now(ZONE));
        punch.setRemark(trimToNull(remark));
        punchMapper.insert(punch);
        return toPunchRespVO(punch);
    }

    @Override
    public ForayAttendancePunchRespVO checkOut(Long userId, String remark) {
        ForayAttendancePunchDO open = punchMapper.selectLatestOpen(userId);
        if (open == null) {
            throw new ServiceException(ATTENDANCE_NOT_CHECKED_IN);
        }
        LocalDateTime now = LocalDateTime.now(ZONE);
        ForayAttendancePunchDO update = new ForayAttendancePunchDO();
        update.setId(open.getId());
        update.setCheckOutAt(now);
        if (trimToNull(remark) != null) {
            update.setRemark(trimToNull(remark));
        }
        punchMapper.updateById(update);
        open.setCheckOutAt(now);
        if (update.getRemark() != null) {
            open.setRemark(update.getRemark());
        }
        return toPunchRespVO(open);
    }

    @Override
    public ForayAttendancePunchRespVO getOpenPunch(Long userId) {
        ForayAttendancePunchDO open = punchMapper.selectLatestOpen(userId);
        return open == null ? null : toPunchRespVO(open);
    }

    // ============================== 周视图 ==============================

    @Override
    public ForayAttendanceWeekRespVO getMyWeek(Long userId, LocalDate weekStart) {
        LocalDate start = resolveWeekStart(weekStart);
        ForayAttendanceWeekDO settled = weekMapper.selectByUserAndWeek(userId, start);
        ForayAttendanceWeekSummary summary = calcWeek(userId, start, weekBaseOf(settled),
                lastWeekHoursOf(userId, start, settled));
        return buildWeekRespVO(userId, summary, settled, loadLeaveDays(userId, start),
                loadDutyRoster(start));
    }

    @Override
    public ForayTeamWeekRespVO getTeamWeek(Long userId, Long deptId, LocalDate weekStart, boolean includeEmpty) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(userId);
        Long targetDept = deptId;
        if (targetDept == null) {
            // 不指定组时取「自己所在的第一个组」，多组用户请显式传 deptId，避免猜错
            targetDept = scope.getDeptIds().isEmpty() ? null : scope.getDeptIds().iterator().next();
        }
        if (targetDept == null) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        if (!dataScopeHelper.canViewDept(scope, targetDept)) {
            // 组长只能看本组；跨组统一 1100009001，与事项/采购同一口径
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        LocalDate start = resolveWeekStart(weekStart);
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);

        List<Long> memberIds = membersOf(targetDept);
        ForayTeamWeekRespVO respVO = new ForayTeamWeekRespVO();
        respVO.setDeptId(targetDept);
        respVO.setWeekStart(start);
        respVO.setWeekEnd(end);
        respVO.setThreshold(ForayAttendanceCalculator.THRESHOLD_HOURS);
        respVO.setMembers(new ArrayList<>());
        if (memberIds.isEmpty()) {
            return respVO;
        }

        Map<Long, List<ForayAttendancePunchDO>> punchesByUser = punchMapper
                .selectListByUsersAndRange(memberIds, start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .stream().collect(Collectors.groupingBy(ForayAttendancePunchDO::getUserId,
                        LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<ForayAttendanceLeaveDO>> leavesByUser = leaveMapper
                .selectListByUsersAndRange(memberIds, start, end.plusDays(1))
                .stream().collect(Collectors.groupingBy(ForayAttendanceLeaveDO::getUserId,
                        LinkedHashMap::new, Collectors.toList()));
        Map<Long, ForayAttendanceWeekDO> settledByUser = weekMapper.selectListByUsersAndWeek(memberIds, start)
                .stream().collect(Collectors.toMap(ForayAttendanceWeekDO::getUserId, row -> row,
                        (left, right) -> right, LinkedHashMap::new));
        Map<LocalDate, List<Long>> dutyRoster = loadDutyRoster(start);

        for (Long memberId : memberIds) {
            List<ForayAttendancePunchDO> punches = punchesByUser.getOrDefault(memberId, List.of());
            List<ForayAttendanceLeaveDO> leaves = leavesByUser.getOrDefault(memberId, List.of());
            if (!includeEmpty && punches.isEmpty() && leaves.isEmpty()) {
                continue;
            }
            ForayAttendanceWeekDO settled = settledByUser.get(memberId);
            ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                    toPunchRows(punches), toLeaveDays(leaves), start,
                    weekBaseOf(settled), lastWeekHoursOf(memberId, start, settled));
            respVO.getMembers().add(buildWeekRespVO(memberId, summary, settled,
                    new LinkedHashSet<>(toLeaveDays(leaves)), dutyRoster));
        }
        return respVO;
    }

    @Override
    public ForayAttendanceWeekSummary calcWeek(Long userId, LocalDate weekStart, BigDecimal weekBase,
                                               BigDecimal lastWeekHours) {
        LocalDate start = resolveWeekStart(weekStart);
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserAndRange(userId,
                start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserAndRange(userId, start, end.plusDays(1));
        return ForayAttendanceCalculator.calcWeek(toPunchRows(punches), toLeaveDays(leaves), start,
                weekBase, lastWeekHours);
    }

    // ============================== 周结算 ==============================

    /**
     * 结算某一周。
     *
     * <p>三条不可动摇的规则（plan.md 6.3 + 用户拍板的口径）：
     * <ol>
     *   <li><b>只写绝对值</b>：{@code hours} 是这一周重算出来的数，不是 {@code old + delta}。
     *       幂等因此是结构性的——同一周跑一百遍，写进去的都是同一个数字；</li>
     *   <li><b>不覆盖已存在的 weekBase</b>：那是「周初时长快照」，由第一次结算时定下，
     *       之后再算也不改，否则「本周时长」会随重跑漂移；</li>
     *   <li><b>时间是服务端的</b>：本周尚未结束的「半周」不结算（Job 只在周一 00:05 结算上一周），
     *       但手动补算历史周一律允许，测试正是靠它验证幂等。</li>
     * </ol>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int settleWeek(LocalDate weekStart) {
        LocalDate start = resolveWeekStart(weekStart);
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        List<Long> userIds = settleTargets(start, end);
        if (userIds.isEmpty()) {
            return 0;
        }
        LocalDate lastStart = start.minusWeeks(1);
        Map<Long, List<ForayAttendancePunchDO>> punchesByUser = punchMapper
                .selectListByUsersAndRange(userIds, start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .stream().collect(Collectors.groupingBy(ForayAttendancePunchDO::getUserId,
                        LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<ForayAttendanceLeaveDO>> leavesByUser = leaveMapper
                .selectListByUsersAndRange(userIds, start, end.plusDays(1))
                .stream().collect(Collectors.groupingBy(ForayAttendanceLeaveDO::getUserId,
                        LinkedHashMap::new, Collectors.toList()));
        Map<Long, ForayAttendanceWeekDO> settledByUser = weekMapper.selectListByUsersAndWeek(userIds, start)
                .stream().collect(Collectors.toMap(ForayAttendanceWeekDO::getUserId, row -> row,
                        (left, right) -> right, LinkedHashMap::new));

        int written = 0;
        for (Long userId : userIds) {
            List<ForayAttendancePunchDO> punches = punchesByUser.getOrDefault(userId, List.of());
            List<ForayAttendanceLeaveDO> leaves = leavesByUser.getOrDefault(userId, List.of());
            ForayAttendanceWeekDO settled = settledByUser.get(userId);
            // 周初快照一旦写过就不再改：第一次结算时以「当时已有的 hours」定锚，缺省 0
            BigDecimal weekBase = settled != null && settled.getWeekBase() != null
                    ? settled.getWeekBase() : BigDecimal.ZERO;
            BigDecimal lastWeekHours = lastWeekHoursOf(userId, start, settled);
            ForayAttendanceWeekSummary summary = ForayAttendanceCalculator.calcWeek(
                    toPunchRows(punches), toLeaveDays(leaves), start, weekBase, lastWeekHours);
            ForayAttendanceWeekDO save = new ForayAttendanceWeekDO();
            save.setUserId(userId);
            save.setWeekStart(start);
            save.setHours(summary.totalHours());
            save.setWeekBase(weekBase);
            save.setLastWeekHours(summary.lastWeekHours());
            save.setOk(summary.ok());
            save.setLastWeekOk(lastWeekOkOf(userId, start, settled));
            save.setOnLeave(summary.onLeave());
            save.setLeaveReason(leaveReasonOf(leaves, summary.onLeave()));
            save.setAnomalyCount(summary.anomalyCount());
            if (settled == null) {
                weekMapper.insert(save);
            } else {
                save.setId(settled.getId());
                weekMapper.updateById(save);
            }
            written++;
        }
        log.info("[settleWeek][周结算完成 weekStart={} 参与人={} 写入={}]", start, userIds.size(), written);
        return written;
    }

    /**
     * 结算参与人：这一周有过打卡或请假的人，再加上册队员。
     *
     * <p>为什么把「在册队员」也纳进来：整周请假的人可能一条打卡都没有，
     * 如果只算「有记录的人」，他的周汇总就永远不存在，页面上会显示成「无数据」而不是「整周请假」。
     * 只纳入在职（{@code status = 0}）的用户，离职的旧人不进新账。
     */
    private List<Long> settleTargets(LocalDate start, LocalDate end) {
        Set<Long> targets = new LinkedHashSet<>();
        punchMapper.selectListByRange(start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .forEach(punch -> targets.add(punch.getUserId()));
        leaveMapper.selectListByRange(start, end.plusDays(1))
                .forEach(leave -> targets.add(leave.getUserId()));
        List<AdminUserDO> active = adminUserService.getUserListAll();
        if (active != null) {
            for (AdminUserDO user : active) {
                if (user != null && user.getId() != null && Integer.valueOf(0).equals(user.getStatus())
                        && user.getDeptId() != null) {
                    targets.add(user.getId());
                }
            }
        }
        return new ArrayList<>(targets);
    }

    /**
     * 整周请假原因：只在这一周确实整周请假时给出，取第一天记录的 reason。
     */
    private static String leaveReasonOf(List<ForayAttendanceLeaveDO> leaves, boolean onLeave) {
        if (!onLeave || leaves == null) {
            return null;
        }
        return leaves.stream().map(ForayAttendanceLeaveDO::getReason).filter(Objects::nonNull).findFirst()
                .orElse(null);
    }

    // ============================== 请假 ==============================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ForayAttendanceLeaveRespVO saveLeave(Long operatorId, ForayAttendanceLeaveSaveReqVO reqVO) {
        Long targetUserId = reqVO.getUserId() == null ? operatorId : reqVO.getUserId();
        validateLeaveTarget(operatorId, targetUserId, reqVO.getLeaveDate());
        if (reqVO.getKind() == null || !LEAVE_KINDS.contains(reqVO.getKind())) {
            throw new ServiceException(ATTENDANCE_LEAVE_KIND_INVALID);
        }
        // 按天覆盖：改类型直接覆盖，不留下两条同一天的请假
        ForayAttendanceLeaveDO existing = leaveMapper.selectByUserAndDate(targetUserId, reqVO.getLeaveDate());
        ForayAttendanceLeaveDO save = new ForayAttendanceLeaveDO();
        save.setUserId(targetUserId);
        save.setLeaveDate(reqVO.getLeaveDate());
        save.setKind(reqVO.getKind());
        save.setReason(trimToNull(reqVO.getReason()));
        if (existing == null) {
            leaveMapper.insert(save);
        } else {
            save.setId(existing.getId());
            leaveMapper.updateById(save);
        }
        ForayAttendanceLeaveRespVO respVO = new ForayAttendanceLeaveRespVO();
        respVO.setUserId(targetUserId);
        respVO.setLeaveDate(save.getLeaveDate());
        respVO.setKind(save.getKind());
        respVO.setReason(save.getReason());
        respVO.setId(save.getId() == null ? existing == null ? null : existing.getId() : save.getId());
        return respVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteLeave(Long operatorId, Long userId, LocalDate leaveDate) {
        Long targetUserId = userId == null ? operatorId : userId;
        validateLeaveTarget(operatorId, targetUserId, leaveDate);
        leaveMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, targetUserId)
                .eq(ForayAttendanceLeaveDO::getLeaveDate, leaveDate));
    }

    @Override
    public List<ForayAttendanceLeaveRespVO> listMyLeave(Long userId, LocalDate beginDate, LocalDate endDateExclusive) {
        return leaveMapper.selectListByUserAndRange(userId, beginDate, endDateExclusive).stream()
                .map(leave -> {
                    ForayAttendanceLeaveRespVO respVO = new ForayAttendanceLeaveRespVO();
                    respVO.setId(leave.getId());
                    respVO.setUserId(leave.getUserId());
                    respVO.setLeaveDate(leave.getLeaveDate());
                    respVO.setKind(leave.getKind());
                    respVO.setReason(leave.getReason());
                    return respVO;
                })
                .collect(Collectors.toList());
    }

    @Override
    public List<ForayAttendanceLeaveRespVO> listTeamLeave(Long operatorId, Long deptId, LocalDate beginDate,
                                                          LocalDate endDateExclusive) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
        Long targetDept = deptId;
        if (targetDept == null) {
            targetDept = scope.getDeptIds().isEmpty() ? null : scope.getDeptIds().iterator().next();
        }
        if (targetDept == null || !dataScopeHelper.canViewDept(scope, targetDept)) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
        List<Long> memberIds = membersOf(targetDept);
        if (memberIds.isEmpty()) {
            return List.of();
        }
        return leaveMapper.selectListByUsersAndRange(memberIds, beginDate, endDateExclusive).stream()
                .map(leave -> {
                    ForayAttendanceLeaveRespVO respVO = new ForayAttendanceLeaveRespVO();
                    respVO.setId(leave.getId());
                    respVO.setUserId(leave.getUserId());
                    respVO.setLeaveDate(leave.getLeaveDate());
                    respVO.setKind(leave.getKind());
                    respVO.setReason(leave.getReason());
                    return respVO;
                })
                .collect(Collectors.toList());
    }

    // ============================== 值日 ==============================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveDuty(Long operatorId, ForayDutySaveReqVO reqVO) {
        // 值日表是全队公共配置：写权限要求「能写全部组」（站长 / 维护员），组长可在本组范围内维护
        dataScopeHelper.requireWritable(operatorId);
        ForayAttendanceDutyModeEnum mode = ForayAttendanceDutyModeEnum.of(reqVO.getDutyDate(), reqVO.getWeekday());
        if (mode == null) {
            throw new ServiceException(ATTENDANCE_DUTY_MODE_INVALID);
        }
        if (reqVO.getWeekday() != null && (reqVO.getWeekday() < 1 || reqVO.getWeekday() > 7)) {
            throw new ServiceException(ATTENDANCE_DUTY_MODE_INVALID);
        }
        List<Long> userIds = distinct(reqVO.getUserIds());
        if (userIds.isEmpty()) {
            throw new ServiceException(ATTENDANCE_DUTY_PERSON_REQUIRED);
        }
        if (userIds.size() != reqVO.getUserIds().size()) {
            // 同一个人被填了两遍：与其静默去重，不如明确拒绝——值班表上的名字是给别人看的，
            // 「填重了」通常意味着填表人以为那里是两班
            throw new ServiceException(ATTENDANCE_DUTY_USER_DUPLICATED);
        }
        requireTeamMembers(userIds);

        ForayAttendanceDutyDO duty = new ForayAttendanceDutyDO();
        duty.setDutyDate(reqVO.getDutyDate());
        duty.setWeekday(reqVO.getWeekday());
        duty.setSort(reqVO.getSort() == null ? 1 : reqVO.getSort());
        duty.setRemark(trimToNull(reqVO.getRemark()));
        Long dutyId = reqVO.getId();
        if (dutyId == null) {
            dutyMapper.insert(duty);
            dutyId = duty.getId();
        } else {
            if (dutyMapper.selectById(dutyId) == null) {
                throw new ServiceException(ATTENDANCE_DUTY_NOT_EXISTS);
            }
            duty.setId(dutyId);
            dutyMapper.updateById(duty);
            dutyPersonMapper.deleteByDutyId(dutyId);
        }
        int sort = 1;
        for (Long personId : userIds) {
            ForayAttendanceDutyPersonDO person = new ForayAttendanceDutyPersonDO();
            person.setDutyId(dutyId);
            person.setUserId(personId);
            person.setSort(sort++);
            dutyPersonMapper.insert(person);
        }
        return dutyId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDuty(Long operatorId, Long id) {
        dataScopeHelper.requireWritable(operatorId);
        if (dutyMapper.selectById(id) == null) {
            throw new ServiceException(ATTENDANCE_DUTY_NOT_EXISTS);
        }
        dutyPersonMapper.deleteByDutyId(id);
        dutyMapper.deleteById(id);
    }

    @Override
    public Map<LocalDate, List<Long>> listDutyRoster(LocalDate beginDate, LocalDate endDateExclusive) {
        return loadDutyRoster(beginDate, endDateExclusive);
    }

    @Override
    public List<ForayDutyRespVO> listDuty() {
        List<ForayAttendanceDutyDO> duties = dutyMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ForayAttendanceDutyDO>()
                        .orderByAsc(ForayAttendanceDutyDO::getWeekday)
                        .orderByAsc(ForayAttendanceDutyDO::getDutyDate)
                        .orderByAsc(ForayAttendanceDutyDO::getSort));
        if (duties.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Long>> personsByDuty = dutyPersonMapper
                .selectListByDutyIds(duties.stream().map(ForayAttendanceDutyDO::getId).collect(Collectors.toList()))
                .stream().collect(Collectors.groupingBy(ForayAttendanceDutyPersonDO::getDutyId,
                        LinkedHashMap::new, Collectors.mapping(ForayAttendanceDutyPersonDO::getUserId,
                                Collectors.toList())));
        List<ForayDutyRespVO> result = new ArrayList<>(duties.size());
        for (ForayAttendanceDutyDO duty : duties) {
            ForayDutyRespVO respVO = new ForayDutyRespVO();
            respVO.setId(duty.getId());
            respVO.setDutyDate(duty.getDutyDate());
            respVO.setWeekday(duty.getWeekday());
            ForayAttendanceDutyModeEnum mode = ForayAttendanceDutyModeEnum.of(duty.getDutyDate(), duty.getWeekday());
            respVO.setMode(mode == null ? null : mode.getMode());
            respVO.setSort(duty.getSort());
            respVO.setRemark(duty.getRemark());
            respVO.setUserIds(personsByDuty.getOrDefault(duty.getId(), List.of()));
            result.add(respVO);
        }
        return result;
    }

    // ============================== 内部工具 ==============================

    /**
     * 把任意日期归一化成该考勤周的周一；为空取本周。
     */
    private LocalDate resolveWeekStart(LocalDate weekStart) {
        return ForayAttendanceCalculator.weekStartOf(weekStart == null ? LocalDate.now(ZONE) : weekStart);
    }

    private ForayAttendanceWeekDO findSettled(Long userId, LocalDate start) {
        return weekMapper.selectByUserAndWeek(userId, start);
    }

    private BigDecimal weekBaseOf(ForayAttendanceWeekDO settled) {
        return settled == null || settled.getWeekBase() == null ? BigDecimal.ZERO : settled.getWeekBase();
    }

    /**
     * 上周时长：优先用已结算行的 {@code lastWeekHours}，没有就实时算上周。
     *
     * <p>实时算这一步只为了让「刚换周还没跑 Job」的页面不至于显示 0——
     * 它不是第二套口径，用的还是同一个纯函数。
     */
    private BigDecimal lastWeekHoursOf(Long userId, LocalDate start, ForayAttendanceWeekDO settled) {
        if (settled != null && settled.getLastWeekHours() != null) {
            return settled.getLastWeekHours();
        }
        LocalDate lastStart = start.minusWeeks(1);
        LocalDate lastEnd = lastStart.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserAndRange(userId,
                lastStart.atStartOfDay(), lastEnd.plusDays(1).atStartOfDay());
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserAndRange(userId, lastStart,
                lastEnd.plusDays(1));
        return ForayAttendanceCalculator.calcWeek(toPunchRows(punches), toLeaveDays(leaves), lastStart)
                .totalHours();
    }

    private boolean lastWeekOkOf(Long userId, LocalDate start, ForayAttendanceWeekDO settled) {
        if (settled != null && settled.getLastWeekOk() != null) {
            return settled.getLastWeekOk();
        }
        LocalDate lastStart = start.minusWeeks(1);
        LocalDate lastEnd = lastStart.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserAndRange(userId,
                lastStart.atStartOfDay(), lastEnd.plusDays(1).atStartOfDay());
        List<ForayAttendanceLeaveDO> leaves = leaveMapper.selectListByUserAndRange(userId, lastStart,
                lastEnd.plusDays(1));
        return ForayAttendanceCalculator.calcWeek(toPunchRows(punches), toLeaveDays(leaves), lastStart).ok();
    }

    private ForayAttendanceWeekRespVO buildWeekRespVO(Long userId, ForayAttendanceWeekSummary summary,
                                                      ForayAttendanceWeekDO settled, Set<LocalDate> leaveDays,
                                                      Map<LocalDate, List<Long>> dutyRoster) {
        ForayAttendanceWeekRespVO respVO = new ForayAttendanceWeekRespVO();
        respVO.setUserId(userId);
        respVO.setWeekStart(summary.weekStart());
        respVO.setWeekEnd(summary.weekEnd());
        respVO.setHours(summary.totalHours());
        respVO.setWeekBase(summary.weekBase());
        respVO.setWeekHours(summary.weekHours());
        respVO.setThreshold(summary.threshold());
        respVO.setOk(summary.ok());
        respVO.setOnLeave(summary.onLeave());
        respVO.setLeaveDays(summary.leaveDays());
        respVO.setAnomalyCount(summary.anomalyCount());
        respVO.setLastWeekHours(summary.lastWeekHours());
        respVO.setLastWeekOk(lastWeekOkOf(userId, summary.weekStart(), settled));
        respVO.setSettledHours(settled == null ? null : settled.getHours());
        List<ForayAttendanceDayRespVO> days = new ArrayList<>(summary.dayRows().size());
        for (ForayAttendanceDayRow row : summary.dayRows()) {
            days.add(toDayRespVO(row, leaveDays.contains(row.day()), dutyRoster));
        }
        respVO.setDays(days);
        return respVO;
    }

    private ForayAttendanceDayRespVO toDayRespVO(ForayAttendanceDayRow row, boolean onLeave,
                                                 Map<LocalDate, List<Long>> dutyRoster) {
        ForayAttendanceDayRespVO respVO = new ForayAttendanceDayRespVO();
        respVO.setDay(row.day());
        respVO.setWeekday(row.day().getDayOfWeek().getValue());
        respVO.setHours(row.hours());
        respVO.setSpans(row.spans());
        respVO.setClosedSessions(row.closedSessions());
        respVO.setOpenSessions(row.openSessions());
        respVO.setFirstCheckInAt(row.firstCheckInAt());
        respVO.setLastCheckOutAt(row.lastCheckOutAt());
        respVO.setOnLeave(onLeave);
        respVO.setAbnormal(row.isAbnormal() && !onLeave);
        respVO.setDutyUserIds(dutyRoster.getOrDefault(row.day(), List.of()));
        return respVO;
    }

    /**
     * 取某周逐日的值日人员：先算这一周的日期区间，再按「日期行优先、星期行兜底」合并。
     */
    private Map<LocalDate, List<Long>> loadDutyRoster(LocalDate start) {
        return loadDutyRoster(start, start.plusDays(ForayAttendanceCalculator.WEEK_DAYS));
    }

    private Map<LocalDate, List<Long>> loadDutyRoster(LocalDate beginDate, LocalDate endDateExclusive) {
        if (beginDate == null || endDateExclusive == null || !endDateExclusive.isAfter(beginDate)) {
            return Map.of();
        }
        List<ForayAttendanceDutyDO> dateRows = dutyMapper.selectListByDateRange(beginDate, endDateExclusive);
        List<ForayAttendanceDutyDO> weekdayRows = dutyMapper.selectListWeekdayRules();
        if (dateRows.isEmpty() && weekdayRows.isEmpty()) {
            return Map.of();
        }
        Set<Long> dutyIds = new LinkedHashSet<>();
        dateRows.forEach(row -> dutyIds.add(row.getId()));
        weekdayRows.forEach(row -> dutyIds.add(row.getId()));
        Map<Long, List<Long>> personsByDuty = dutyPersonMapper.selectListByDutyIds(dutyIds).stream()
                .collect(Collectors.groupingBy(ForayAttendanceDutyPersonDO::getDutyId,
                        LinkedHashMap::new, Collectors.mapping(ForayAttendanceDutyPersonDO::getUserId,
                                Collectors.toList())));

        Map<LocalDate, List<Long>> roster = new LinkedHashMap<>();
        for (LocalDate day = beginDate; day.isBefore(endDateExclusive); day = day.plusDays(1)) {
            List<Long> datePersons = new ArrayList<>();
            for (ForayAttendanceDutyDO row : dateRows) {
                if (day.equals(row.getDutyDate())) {
                    datePersons.addAll(personsByDuty.getOrDefault(row.getId(), List.of()));
                }
            }
            List<Long> weekdayPersons = new ArrayList<>();
            for (ForayAttendanceDutyDO row : weekdayRows) {
                if (Objects.equals(row.getWeekday(), day.getDayOfWeek().getValue())) {
                    weekdayPersons.addAll(personsByDuty.getOrDefault(row.getId(), List.of()));
                }
            }
            List<Long> merged = ForayAttendanceDutyModeEnum.preferDateRows(datePersons, weekdayPersons);
            if (!merged.isEmpty()) {
                roster.put(day, merged);
            }
        }
        return roster;
    }

    private Set<LocalDate> loadLeaveDays(Long userId, LocalDate start) {
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        return new LinkedHashSet<>(toLeaveDays(leaveMapper.selectListByUserAndRange(userId, start, end.plusDays(1))));
    }

    private List<LocalDate> toLeaveDays(Collection<ForayAttendanceLeaveDO> leaves) {
        if (leaves == null || leaves.isEmpty()) {
            return List.of();
        }
        Set<LocalDate> days = new LinkedHashSet<>();
        for (ForayAttendanceLeaveDO leave : leaves) {
            if (leave.getLeaveDate() != null) {
                days.add(leave.getLeaveDate());
            }
        }
        return new ArrayList<>(days);
    }

    private List<ForayAttendancePunchRow> toPunchRows(Collection<ForayAttendancePunchDO> punches) {
        if (punches == null || punches.isEmpty()) {
            return List.of();
        }
        List<ForayAttendancePunchRow> rows = new ArrayList<>(punches.size());
        for (ForayAttendancePunchDO punch : punches) {
            rows.add(new ForayAttendancePunchRow(punch.getCheckInAt(), punch.getCheckOutAt()));
        }
        return rows;
    }

    private ForayAttendancePunchRespVO toPunchRespVO(ForayAttendancePunchDO punch) {
        ForayAttendancePunchRespVO respVO = new ForayAttendancePunchRespVO();
        respVO.setId(punch.getId());
        respVO.setUserId(punch.getUserId());
        respVO.setCheckInAt(punch.getCheckInAt());
        respVO.setCheckOutAt(punch.getCheckOutAt());
        respVO.setRemark(punch.getRemark());
        respVO.setClosed(punch.getCheckOutAt() != null);
        return respVO;
    }

    /**
     * 值日人员必须是本队在职成员。
     *
     * <p>值日表会出现在每个人的周视图里，把队外账号（或已离职的人）排进去等于给全队派了一个查不到人的岗；
     * 这里用「全部在职用户」做白名单，跨组是允许的——值日本来就是全队轮值，不是各组各排。
     */
    private void requireTeamMembers(List<Long> userIds) {
        List<AdminUserDO> all = adminUserService.getUserListAll();
        Set<Long> activeIds = new HashSet<>();
        if (all != null) {
            for (AdminUserDO user : all) {
                if (user != null && user.getId() != null && Integer.valueOf(0).equals(user.getStatus())) {
                    activeIds.add(user.getId());
                }
            }
        }
        for (Long userId : userIds) {
            if (!activeIds.contains(userId)) {
                throw new ServiceException(ATTENDANCE_DUTY_USER_NOT_IN_TEAM);
            }
        }
    }

    /**
     * 组内成员编号：只取 {@code system_users.dept_id} 命中的在职用户。
     */
    private List<Long> membersOf(Long deptId) {
        if (deptId == null) {
            return List.of();
        }
        List<AdminUserDO> users = adminUserService.getUserListByDeptIds(Collections.singletonList(deptId));
        if (users == null || users.isEmpty()) {
            return List.of();
        }
        return users.stream().filter(Objects::nonNull).map(AdminUserDO::getId).filter(Objects::nonNull)
                .distinct().sorted().collect(Collectors.toList());
    }

    /**
     * 请假的目标人与操作人校验。
     *
     * <p>本人随时可以录自己的；代录要求「操作人可见目标人所在部门」——
     * 组长代本组队员、维护员代任何人，跨组一律 1100009001。
     */
    private void validateLeaveTarget(Long operatorId, Long targetUserId, LocalDate leaveDate) {
        if (leaveDate == null) {
            throw new ServiceException(ATTENDANCE_LEAVE_DATE_OUT_OF_RANGE);
        }
        if (!Objects.equals(operatorId, targetUserId)) {
            ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
            AdminUserDO target = adminUserService.getUser(targetUserId);
            Long targetDept = target == null ? null : target.getDeptId();
            if (target == null || !dataScopeHelper.canViewDept(scope, targetDept)) {
                throw new ServiceException(ATTENDANCE_USER_NOT_IN_SCOPE);
            }
        }
    }

    private static List<Long> distinct(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
    }

    private static String trimToNull(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}