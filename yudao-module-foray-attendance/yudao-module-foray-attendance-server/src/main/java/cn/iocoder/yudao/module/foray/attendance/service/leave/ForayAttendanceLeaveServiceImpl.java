package cn.iocoder.yudao.module.foray.attendance.service.leave;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeaveCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeavePageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceLeaveMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_ALREADY_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_DATE_OUT_OF_RANGE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.LEAVE_NOT_OWNER;

/**
 * 请假 Service 实现。
 *
 * <p>关键决定：<b>一天一行</b>。跨天请假在落库时展开，结算只问「这一周哪几天请假」，
 * 不在纯函数里做区间交集——区间运算在周边界上最容易出错，而且出错时表现为「少请了一天」，
 * 很难被发现。展开后，唯一键 {@code (tenant_id, user_id, leave_date)} 自然就把重复请假挡住了。
 */
@Service
@Slf4j
public class ForayAttendanceLeaveServiceImpl implements ForayAttendanceLeaveService {

    /**
     * 单次请假的跨度上限（天）：防止误填 1990~2099 这类数据把表撑爆。
     */
    static final int MAX_LEAVE_DAYS = 366;

    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;

    /** 变更重算入口：请假创建/删除事务提交后只重算受影响用户周。可空（既有单测不注入）。 */
    @Resource
    private ForayAttendanceChangeRecalcService changeRecalcService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int createLeave(ForayAttendanceLeaveCreateReqVO reqVO) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDate start = reqVO.getStartDate();
        LocalDate end = reqVO.getEndDate() == null ? start : reqVO.getEndDate();
        if (end.isBefore(start)) {
            throw exception(LEAVE_DATE_OUT_OF_RANGE);
        }
        if (ForayAttendanceCalculator.daysBetween(start, end) + 1 > MAX_LEAVE_DAYS) {
            throw exception(LEAVE_DATE_OUT_OF_RANGE);
        }
        // 先整体判重再整体插入：不允许「插了一半才发现周四已经请过假」，那是写到一半的脏数据
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            ForayAttendanceLeaveDO existing = leaveMapper.selectByUserIdAndLeaveDate(userId, day);
            if (existing != null) {
                log.warn("[createLeave][用户({}) 日期({}) 已存在请假({})，拒绝重复申请]", userId, day, existing.getId());
                throw exception(LEAVE_ALREADY_EXISTS);
            }
            days.add(day);
        }
        int created = 0;
        for (LocalDate day : days) {
            ForayAttendanceLeaveDO leave = ForayAttendanceLeaveDO.builder()
                    .userId(userId)
                    .leaveDate(day)
                    .leaveKind(reqVO.getLeaveKind())
                    .reason(reqVO.getReason())
                    .build();
            try {
                leaveMapper.insert(leave);
                created++;
            } catch (DuplicateKeyException ex) {
                // 并发下同一人同一天被两次提交：唯一键兜底，整体回滚（外层事务），不留半条
                log.warn("[createLeave][用户({}) 日期({}) 并发撞唯一键，回滚整批]", userId, day);
                throw exception(LEAVE_ALREADY_EXISTS);
            }
        }
        if (created > 0 && changeRecalcService != null) {
            // 请假跨越的每一周都受影响：把区间内所有周一交给变更重算，已结算且指纹变化才建新版本
            List<LocalDate> weekStarts = new ArrayList<>();
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
                weekStarts.add(ForayAttendanceCalculator.weekStartOf(day));
            }
            changeRecalcService.recalcForUserWeeks(userId, weekStarts);
        }
        return created;
    }

    /**
     * 删除请假。
     *
     * <p>只能删本人的（H2）：用户编号不从入参取，直接从登录态拿，
     * 这样「删别人的请假来把自己那周的异常抹掉」在接口层面就做不到。
     * 删请假会改变周结算输入，所以整体放在事务里。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteLeave(Long id) {
        ForayAttendanceLeaveDO leave = leaveMapper.selectById(id);
        if (leave == null) {
            throw exception(LEAVE_NOT_EXISTS);
        }
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        if (!Objects.equals(leave.getUserId(), loginUserId)) {
            log.warn("[deleteLeave][登录人({}) 试图删除他人({}) 的请假({})，拒绝]", loginUserId, leave.getUserId(), id);
            throw exception(LEAVE_NOT_OWNER);
        }
        leaveMapper.deleteById(id);
        if (changeRecalcService != null) {
            changeRecalcService.recalcForUserWeeks(leave.getUserId(), List.of(leave.getLeaveDate()));
        }
    }

    @Override
    public PageResult<ForayAttendanceLeaveDO> getMyLeavePage(ForayAttendanceLeavePageReqVO reqVO) {
        return leaveMapper.selectPage(SecurityFrameworkUtils.getLoginUserId(), reqVO);
    }

    @Override
    public PageResult<ForayAttendanceLeaveDO> getLeavePage(ForayAttendanceLeavePageReqVO reqVO) {
        return leaveMapper.selectPage(reqVO);
    }

    @Override
    public List<LocalDate> getLeaveDates(Long userId, LocalDate weekStart) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        LocalDate end = start.plusDays(ForayAttendanceCalculator.WEEK_DAYS - 1L);
        List<ForayAttendanceLeaveDO> list = leaveMapper.selectListByUserIdAndDateRange(userId, start, end);
        List<LocalDate> dates = new ArrayList<>(list.size());
        for (ForayAttendanceLeaveDO leave : list) {
            dates.add(leave.getLeaveDate());
        }
        return dates;
    }

}
