package cn.foray.oa.server.service.overview;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.server.controller.admin.overview.vo.ForayOverviewRespVO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceWeekDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceWeekMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 总览实现：全部走 SQL 计数，避免把业务表读进内存。
 *
 * <p>两条强制约束：
 * <ol>
 *   <li>{@code visibleDeptIds == null} 表示全组可见（站长 / 维护员），不加组条件；
 *       空集合表示一个组都不可见，必须拼 {@code 1 = 0}，**绝不能**忘了加条件退化成查全部
 *       ——这是阶段 2 踩过的坑（{@code IN ()} 被优化器当成恒真）。</li>
 *   <li>「已完成」一律以 {@code accept_result = 1} 为准，不看 {@code exec_status}。
 *       事项的执行状态与验收状态是两条独立链路，只看 exec_status 会把「自评完成但没验收」
 *       算成完成，这正是 docs/stage0-field-mapping.md §2.2.1 要求的口径。</li>
 * </ol>
 */
@Slf4j
@Service
public class ForayOverviewServiceImpl implements ForayOverviewService {

    /**
     * 临期阈值：72 小时。与 {@code DUE_SOON_HOURS} 口径一致。
     */
    public static final int DUE_SOON_HOURS = 72;

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private ForayAttendanceWeekMapper weekMapper;

    @Override
    public ForayOverviewRespVO getOverview(List<Long> visibleDeptIds) {
        ForayOverviewRespVO resp = new ForayOverviewRespVO();
        resp.setVisibleDeptIds(visibleDeptIds);
        resp.setAllGroups(visibleDeptIds == null);
        resp.setProjects(projectBlock(visibleDeptIds));
        resp.setTasks(taskBlock(visibleDeptIds));
        resp.setProcurement(procurementBlock(visibleDeptIds));
        resp.setAttendance(attendanceBlock());
        return resp;
    }

    // ==================== 项目 ====================

    private ForayOverviewRespVO.ProjectBlock projectBlock(List<Long> visible) {
        ForayOverviewRespVO.ProjectBlock block = new ForayOverviewRespVO.ProjectBlock();
        String base = " FROM foray_project WHERE deleted = 0" + deptClause("owner_dept_id", visible);
        block.setTotal(count("SELECT COUNT(*)" + base));
        block.setPreparing(count("SELECT COUNT(*)" + base + statusClause("筹备中")));
        block.setInProgress(count("SELECT COUNT(*)" + base + statusClause("进行中")));
        block.setFinished(count("SELECT COUNT(*)" + base + statusClause("已结束")));
        block.setArchived(count("SELECT COUNT(*)" + base + statusClause("已归档")));
        return block;
    }

    /**
     * 项目状态是字符串列，值直接来自 {@code ForayProjectStatusEnum.getValue()}。
     * 不拼进 {@code base} 是为了让四个计数共用同一个前缀，改一处自动生效。
     */
    private static String statusClause(String status) {
        return " AND status = '" + status + "'";
    }

    // ==================== 事项 ====================

    private ForayOverviewRespVO.TaskBlock taskBlock(List<Long> visible) {
        ForayOverviewRespVO.TaskBlock block = new ForayOverviewRespVO.TaskBlock();
        String base = " FROM foray_task WHERE deleted = 0" + deptClause("owner_dept_id", visible);
        block.setTotal(count("SELECT COUNT(*)" + base));
        block.setNotStarted(count("SELECT COUNT(*)" + base + " AND exec_status = 0"));
        block.setInProgress(count("SELECT COUNT(*)" + base + " AND exec_status = 1"));
        block.setBlocked(count("SELECT COUNT(*)" + base + " AND exec_status = 2"));
        block.setDone(count("SELECT COUNT(*)" + base + " AND accept_result = 1"));
        block.setCancelled(count("SELECT COUNT(*)" + base + " AND (accept_result = 3 OR exec_status = 4)"));

        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalDateTime soon = now.plusHours(DUE_SOON_HOURS);
        // 逾期 / 临期都只看「还没完成」的事项：已完成的旧截止不应算进风险。
        String openClause = " AND (accept_result IS NULL OR accept_result <> 1) AND exec_status <> 4";
        block.setOverdue(count("SELECT COUNT(*)" + base + openClause + dueBefore(now)));
        block.setDueSoon(count("SELECT COUNT(*)" + base + openClause + dueBetween(now, soon)));
        block.setCompletionRate(rate(block.getDone(), block.getTotal()));
        return block;
    }

    /**
     * 截止边界早于 {@code boundary}。纯日期事项的边界是「当天 00:00」，
     * 因此 {due_date < 今天} 等价于「期限已过完一整天」；当天到期的纯日期不算逾期。
     */
    private static String dueBefore(LocalDateTime boundary) {
        return " AND ((due_time IS NOT NULL AND due_time < '" + ts(boundary) + "')"
                + " OR (due_time IS NULL AND due_date IS NOT NULL AND due_date < '" + boundary.toLocalDate() + "'))";
    }

    private static String dueBetween(LocalDateTime from, LocalDateTime to) {
        return " AND ((due_time IS NOT NULL AND due_time >= '" + ts(from) + "' AND due_time < '" + ts(to) + "')"
                + " OR (due_time IS NULL AND due_date IS NOT NULL AND due_date >= '" + from.toLocalDate()
                + "' AND due_date < '" + to.toLocalDate() + "'))";
    }

    private static String ts(LocalDateTime value) {
        return value.withNano(0).toString().replace('T', ' ');
    }

    // ==================== 采购 ====================

    private ForayOverviewRespVO.ProcurementBlock procurementBlock(List<Long> visible) {
        ForayOverviewRespVO.ProcurementBlock block = new ForayOverviewRespVO.ProcurementBlock();
        String head = "SELECT COUNT(*) FROM foray_procurement p WHERE p.deleted = 0";
        block.setTotal(count(head + procurementDeptClause(visible)));
        block.setPendingApproval(count(head + " AND p.leader_approval IS NULL" + procurementDeptClause(visible)));
        block.setApproved(count(head + " AND p.leader_approval = 1 AND p.purchased = 0" + procurementDeptClause(visible)));
        block.setPurchased(count(head + " AND p.purchased = 1" + procurementDeptClause(visible)));
        String sumSql = "SELECT COALESCE(SUM(p.total_price), 0) FROM foray_procurement p"
                + " WHERE p.deleted = 0 AND p.leader_approval = 1" + procurementDeptClause(visible);
        block.setTotalAmount(decimal(sumSql));
        return block;
    }

    /**
     * 采购的组归属在主责子表 {@code foray_procurement_group} 上，不是主表的列。
     */
    private static String procurementDeptClause(List<Long> visible) {
        if (visible == null) {
            return "";
        }
        if (visible.isEmpty()) {
            return " AND 1 = 0";
        }
        return " AND p.id IN (SELECT procurement_id FROM foray_procurement_group WHERE deleted = 0"
                + " AND dept_id IN (" + join(visible) + "))";
    }

    // ==================== 考勤 ====================

    /**
     * 本周考勤：直接读 {@code foray_attendance_week} 的周汇总，不重算打卡。
     *
     * <p>为什么不在这里重算：周汇总是结算 Job 算完后落库的绝对值，
     * 总览再算一遍就会出现「总览说 31 小时、考勤页说 30 小时」的双口径。
     * 达标判定沿用 {@code ForayAttendanceCalculator} 的「严格大于 30 小时」。
     */
    private ForayOverviewRespVO.AttendanceBlock attendanceBlock() {
        ForayOverviewRespVO.AttendanceBlock block = new ForayOverviewRespVO.AttendanceBlock();
        LocalDate weekStart = ForayAttendanceCalculator.weekStartOf(LocalDate.now(ZONE));
        List<ForayAttendanceWeekDO> rows = weekMapper.selectListByWeek(weekStart);
        long settled = 0;
        long ok = 0;
        long onLeave = 0;
        long anomaly = 0;
        for (ForayAttendanceWeekDO row : rows) {
            settled++;
            boolean leave = Boolean.TRUE.equals(row.getOnLeave());
            if (leave) {
                onLeave++;
                continue;
            }
            BigDecimal hours = row.getHours();
            if (hours != null && hours.compareTo(ForayAttendanceCalculator.THRESHOLD_HOURS) > 0) {
                ok++;
            }
            Integer anomalyCount = row.getAnomalyCount();
            if (anomalyCount != null && anomalyCount > 0) {
                anomaly += anomalyCount;
            }
        }
        block.setSettledMembers(settled);
        block.setOkMembers(ok);
        block.setOnLeaveMembers(onLeave);
        block.setAnomalyMembers(anomaly);
        // 达标率的分母排除整周请假：请假不参与达标判定（plan.md §2）。
        block.setOkRate(rate(ok, settled - onLeave));
        return block;
    }

    // ==================== 工具 ====================

    /**
     * 完成率：整数百分比，四舍五入；零分母返回 0（页面显示「暂无」由前端按 total = 0 判断）。
     *
     * <p>为什么不用 {@code Math.round(done * 100.0 / total)}：浮点在小数值上会出现
     * 「1/3 显示 33、2/3 显示 67」之外的不一致，这里用整数算式 {@code (done*200 + n) / (2n)}，
     * 与 docs/stage0-field-mapping.md §2.2.4 给出的项目完成率公式同源。
     */
    static int rate(long numerator, long denominator) {
        if (denominator <= 0) {
            return 0;
        }
        return (int) ((numerator * 200 + denominator) / (2 * denominator));
    }

    private static String deptClause(String column, List<Long> visible) {
        if (visible == null) {
            return "";
        }
        if (visible.isEmpty()) {
            return " AND 1 = 0";
        }
        return " AND " + column + " IN (" + join(visible) + ")";
    }

    private static String join(List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ids.get(i));
        }
        return sb.toString();
    }

    private long count(String sql) {
        try {
            Long value = jdbcTemplate.queryForObject(sql, Long.class);
            return value == null ? 0 : value;
        } catch (RuntimeException ex) {
            log.warn("[count] 统计失败，返回 0: {}", sql, ex);
            return 0;
        }
    }

    private BigDecimal decimal(String sql) {
        try {
            BigDecimal value = jdbcTemplate.queryForObject(sql, BigDecimal.class);
            return value == null ? BigDecimal.ZERO : value;
        } catch (RuntimeException ex) {
            log.warn("[decimal] 统计失败，返回 0: {}", sql, ex);
            return BigDecimal.ZERO;
        }
    }

}