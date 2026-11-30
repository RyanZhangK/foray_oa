package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceLeaveDO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendancePunchDO;
import cn.foray.oa.server.dal.dataobject.milestone.ForayMilestoneDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskExtraProjectDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceLeaveMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendancePunchMapper;
import cn.foray.oa.server.dal.mysql.milestone.ForayMilestoneMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.dal.mysql.schedule.ForayScheduleMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskExtraProjectMapper;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceDutyMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskMapper;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 迁移回查用的「已存在目标行」查询。
 *
 * <p>为什么需要它：迁移的幂等靠 {@code foray_legacy_id_map}，但断点重跑时会出现
 * 「业务行已经写进去、映射还没登记」的窗口（进程被 kill 在事务提交与下一批之间）。
 * 这时如果只认映射，重跑会再插一条同名项目/事项，库里的数据就翻倍了。
 *
 * <p>所以每张表配一个「业务键自然判据」回查：项目按名称、事项按名称+主责组、
 * 里程碑按名称+项目、日程按名称+开始时刻、采购单按名称+赛季、值日按日期/星期。
 * 命中就复用已有 id 并补登记映射，而不是再插一行。
 *
 * <p>这些查询都在服务端执行，租户上下文与迁移主流程一致（忽略租户，走 ignore-tables）。
 */
@Slf4j
@Service
public class LegacyLookup {

    @Resource
    private ForayProjectMapper projectMapper;

    @Resource
    private ForayAttendanceDutyMapper dutyMapper;

    @Resource
    private AdminUserMapper adminUserMapper;

    @Resource
    private ForayTaskMapper taskMapper;

    @Resource
    private ForayTaskExtraProjectMapper taskExtraProjectMapper;

    @Resource
    private ForayMilestoneMapper milestoneMapper;

    @Resource
    private ForayScheduleMapper scheduleMapper;

    @Resource
    private ForayProcurementMapper procurementMapper;

    @Resource
    private ForayProcurementGroupMapper procurementGroupMapper;

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    @Resource
    private ForayAttendanceLeaveMapper leaveMapper;

    /**
     * 按名称找项目。
     */
    public ForayProjectDO findProjectByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return withTenantIgnore(() -> projectMapper.selectOne(ForayProjectDO::getName, name));
    }

    /**
     * 按「名称 + 主责组」找事项：同名事项在不同组下是两条合法数据。
     */
    public ForayTaskDO findTaskByNameAndDept(String name, Long ownerDeptId) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return withTenantIgnore(() -> {
            List<ForayTaskDO> list = taskMapper.selectList(ForayTaskDO::getName, name);
            for (ForayTaskDO task : list) {
                if (ownerDeptId == null ? task.getOwnerDeptId() == null : ownerDeptId.equals(task.getOwnerDeptId())) {
                    return task;
                }
            }
            return null;
        });
    }

    /**
     * 事项的附加项目是否已经登记过（重跑时避免重复插子表）。
     */
    public boolean hasTaskExtraProject(Long taskId, Long projectId) {
        return withTenantIgnore(() -> !taskExtraProjectMapper.selectListByTaskId(taskId).isEmpty()
                && taskExtraProjectMapper.selectListByTaskId(taskId).stream()
                .anyMatch(row -> projectId.equals(row.getProjectId())));
    }

    /**
     * 按「名称 + 项目」找里程碑。
     */
    public ForayMilestoneDO findMilestoneByNameAndProject(String name, Long projectId) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return withTenantIgnore(() -> {
            List<ForayMilestoneDO> list = milestoneMapper.selectList(ForayMilestoneDO::getName, name);
            for (ForayMilestoneDO row : list) {
                if (projectId == null ? row.getProjectId() == null : projectId.equals(row.getProjectId())) {
                    return row;
                }
            }
            return null;
        });
    }

    /**
     * 按「名称 + 开始时刻」找日程。
     */
    public ForayScheduleDO findScheduleByNameAndStart(String name, java.time.LocalDateTime startTime) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return withTenantIgnore(() -> {
            List<ForayScheduleDO> list = scheduleMapper.selectList(ForayScheduleDO::getName, name);
            for (ForayScheduleDO row : list) {
                if (startTime == null ? row.getStartTime() == null : startTime.equals(row.getStartTime())) {
                    return row;
                }
            }
            return null;
        });
    }

    /**
     * 按「名称 + 赛季」找采购单。
     */
    public ForayProcurementDO findProcurementByNameAndSeason(String name, String season) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return withTenantIgnore(() -> {
            List<ForayProcurementDO> list = procurementMapper.selectList(ForayProcurementDO::getName, name);
            for (ForayProcurementDO row : list) {
                String rowSeason = row.getSeason() == null ? "" : row.getSeason();
                String want = season == null ? "" : season;
                if (rowSeason.equals(want)) {
                    return row;
                }
            }
            return null;
        });
    }

    /**
     * 采购单已归属的组。
     */
    public Set<Long> findProcurementDeptIds(Long procurementId) {
        return withTenantIgnore(() -> {
            Set<Long> ids = new LinkedHashSet<>();
            for (ForayProcurementGroupDO row : procurementGroupMapper.selectListByProcurementId(procurementId)) {
                ids.add(row.getDeptId());
            }
            return ids;
        });
    }

    /**
     * 某人某天是否已有打卡记录（值日与考勤迁移共用）。
     */
    public List<ForayAttendancePunchDO> findPunches(Long userId, java.time.LocalDateTime begin, java.time.LocalDateTime endExclusive) {
        return withTenantIgnore(() -> punchMapper.selectListByUserAndRange(userId, begin, endExclusive));
    }

    /**
     * 某人某天的请假记录。
     */
    public List<ForayAttendanceLeaveDO> findLeaves(Long userId, java.time.LocalDate begin, java.time.LocalDate endExclusive) {
        return withTenantIgnore(() -> leaveMapper.selectListByUserAndRange(userId, begin, endExclusive));
    }

    /**
     * 统计已存在的行数，供迁移报告里「前后行数」核对。
     */
    public long countRows(String targetTable) {
        Long count = withTenantIgnore(() -> switch (targetTable) {
            case "foray_project" -> projectMapper.selectCount(null);
            case "foray_task" -> taskMapper.selectCount(null);
            case "foray_milestone" -> milestoneMapper.selectCount(null);
            case "foray_schedule" -> scheduleMapper.selectCount(null);
            case "foray_procurement" -> procurementMapper.selectCount(null);
            case "foray_attendance_duty" -> dutyMapper.selectCount(null);
            case "system_users" -> adminUserMapper.selectCount(null);
            default -> null;
        });
        return count == null ? -1L : count;
    }

    /**
     * 统计一组目标 id 是否都还存在（外键完整性校验用）。
     */
    public Collection<Long> existingIds(String targetTable, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return withTenantIgnore(() -> switch (targetTable) {
            case "foray_project" -> projectMapper.selectBatchIds(ids).stream().map(ForayProjectDO::getId).toList();
            case "foray_task" -> taskMapper.selectBatchIds(ids).stream().map(ForayTaskDO::getId).toList();
            default -> List.of();
        });
    }

    private <T> T withTenantIgnore(Supplier<T> action) {
        Boolean previous = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            return action.get();
        } finally {
            TenantContextHolder.setIgnore(Boolean.TRUE.equals(previous));
        }
    }

}