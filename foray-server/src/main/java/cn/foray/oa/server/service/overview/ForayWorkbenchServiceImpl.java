package cn.foray.oa.server.service.overview;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;
import cn.foray.oa.server.controller.admin.overview.vo.ForayWorkbenchRespVO;
import cn.foray.oa.server.dal.dataobject.attendance.ForayAttendanceWeekDO;
import cn.foray.oa.server.dal.mysql.attendance.ForayAttendanceWeekMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskOwnerMapper;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工作台实现。
 *
 * <p>三个刻意的限制：
 * <ol>
 *   <li><b>待办只认「主责人或协作人包含我」</b>：不把「我所在组的全部事项」都塞进来，
 *       否则组长的日常工作台会变成全组欠账清单，反而看不出自己该做什么。</li>
 *   <li><b>待办列表有上限（{@value #TODO_LIMIT}）</b>：工作台是「一眼看过去」的页面，
 *       真正的全量列表去事项页翻；这里只给最紧急的几条，按截止边界升序、无截止排最后。</li>
 *   <li><b>逾期先于临期</b>：同时逾期的条目已经黄了，不该和「还有 70 小时」的混在一起排。</li>
 * </ol>
 *
 * <p>口径复用：未完成判定 = {@code accept_result <> 1 AND exec_status <> 4}；
 * 逾期 / 临期边界与 {@link ForayOverviewServiceImpl} 完全一致（同为 72 小时、纯日期按次日 00:00）。
 * 两处口径若有差异，页面上的「逾期 2 个」和列表里能点开的条目就会对不上。
 */
@Slf4j
@Service
public class ForayWorkbenchServiceImpl implements ForayWorkbenchService {

    /**
     * 工作台待办列表条数上限。
     */
    public static final int TODO_LIMIT = 20;

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private ForayTaskOwnerMapper taskOwnerMapper;

    @Resource
    private ForayAttendanceWeekMapper weekMapper;

    @Resource
    private cn.foray.oa.server.service.migration.ForayMigrationIssueService issueService;

    @Override
    public ForayWorkbenchRespVO getWorkbench(Long userId, List<Long> visibleDeptIds) {
        ForayWorkbenchRespVO resp = new ForayWorkbenchRespVO();
        String mine = mineClause(userId);
        resp.setSummary(summary(userId, mine));
        resp.setItems(items(userId, mine));
        resp.setPendingProcurementCount(pendingProcurement(userId, visibleDeptIds));
        resp.setAttendance(weekCard(userId));
        resp.setRisks(risks());
        return resp;
    }

    // ==================== 摘要 ====================

    private ForayWorkbenchSummaryRespDTO summary(Long userId, String mine) {
        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalDateTime soon = now.plusHours(ForayOverviewServiceImpl.DUE_SOON_HOURS);
        String openCondition = "t.deleted = 0 AND " + mine
                + " AND (t.accept_result IS NULL OR t.accept_result <> 1) AND t.exec_status <> 4";
        String open = "SELECT COUNT(*) FROM foray_task t WHERE " + openCondition;
        ForayWorkbenchSummaryRespDTO dto = new ForayWorkbenchSummaryRespDTO();
        dto.setUserId(userId);
        dto.setOpenCount((int) count(open));
        dto.setOverdueCount((int) count(open + overdueClause(now)));
        dto.setDueSoonCount((int) count(open + dueSoonClause(now, soon)));
        dto.setMissingDueCount((int) count(open + " AND t.due_time IS NULL AND t.due_date IS NULL"));
        dto.setNextDueBoundary(nextDueBoundary(openCondition, now));
        dto.setSampledAt(now);
        return dto;
    }

    /**
     * 「与我有关」：主责人包含我。协作人包含我由调用方通过 {@code mineClause} 一起拼进去，
     * 这里只处理主责人一侧——协作是部门级的（{@code foray_task_collab.dept_id}），
     * 与具体人员无关，因此不按 userId 过滤。
     */
    private static String mineClause(Long userId) {
        return " t.id IN (SELECT task_id FROM foray_task_owner WHERE deleted = 0 AND user_id = " + userId + ")";
    }

    private Long nextDueBoundary(String condition, LocalDateTime now) {
        // 纯日期按「哪天算逾期」口径取次日 00:00（DATE_ADD 1 day），与 resolveDue/overdueClause/dueSoonClause 一致；
        // 否则纯日期 due_date = 今天 会被 CAST 成当天 00:00，导致「下次到期」比真实逾期点早 24 小时。
        String sql = "SELECT MIN(COALESCE(t.due_time, DATE_ADD(CAST(t.due_date AS DATETIME), INTERVAL 1 DAY))) FROM foray_task t WHERE "
                + condition;
        try {
            Object value = jdbcTemplate.queryForObject(sql, Object.class);
            if (value == null) {
                return null;
            }
            if (value instanceof LocalDateTime dateTime) {
                return dateTime.atZone(ZONE).toInstant().toEpochMilli();
            }
            if (value instanceof java.sql.Timestamp timestamp) {
                return timestamp.toLocalDateTime().atZone(ZONE).toInstant().toEpochMilli();
            }
            return null;
        } catch (RuntimeException ex) {
            log.warn("[nextDueBoundary] 统计失败: {}", sql, ex);
            return null;
        }
    }

    // ==================== 待办列表 ====================

    private List<ForayWorkbenchRespVO.WorkbenchItem> items(Long userId, String mine) {
        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalDateTime soon = now.plusHours(ForayOverviewServiceImpl.DUE_SOON_HOURS);
        String sql = "SELECT t.id, t.name, t.project_id, t.priority, t.exec_status, t.accept_result,"
                + " t.due_time, t.due_date, t.due_precision"
                + " FROM foray_task t WHERE t.deleted = 0 AND " + mine
                + " AND (t.accept_result IS NULL OR t.accept_result <> 1) AND t.exec_status <> 4"
                // 无截止的排最后：COALESCE 给出极大值，避免 NULL 在 MySQL 里排在第一条
                + " ORDER BY COALESCE(t.due_time, CAST(t.due_date AS DATETIME), '2100-01-01 00:00:00') ASC, t.id ASC"
                + " LIMIT " + TODO_LIMIT;
        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql);
        } catch (RuntimeException ex) {
            log.warn("[items] 查询失败，返回空列表: {}", sql, ex);
            return List.of();
        }
        List<ForayWorkbenchRespVO.WorkbenchItem> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            ForayWorkbenchRespVO.WorkbenchItem item = new ForayWorkbenchRespVO.WorkbenchItem();
            item.setId(asLong(row.get("id")));
            item.setName(asString(row.get("name")));
            item.setProjectId(asLong(row.get("project_id")));
            item.setPriority(asString(row.get("priority")));
            item.setExecStatusLabel(execStatusLabel(asInt(row.get("exec_status"))));
            Due due = resolveDue(row.get("due_time"), row.get("due_date"));
            item.setDueBoundary(due.boundary());
            item.setDueDateOnly(due.dateOnly());
            item.setOverdue(due.boundary() != null && due.boundary() < now.atZone(ZONE).toInstant().toEpochMilli());
            item.setDueSoon(due.boundary() != null
                    && due.boundary() >= now.atZone(ZONE).toInstant().toEpochMilli()
                    && due.boundary() < soon.atZone(ZONE).toInstant().toEpochMilli());
            items.add(item);
        }
        return items;
    }

    private record Due(Long boundary, Boolean dateOnly) {
    }

    /**
     * 截止边界口径：精确时刻直接用 due_time；只有日期时取**次日 00:00 排他**。
     *
     * <p>纯日期「这一天结束前都算没到期」——与 {@link ForayDueRule#dueBoundary} 及同文件
     * {@link #overdueClause}/{@link #dueSoonClause}（due_date &lt; today）保持一致：截止日
     * 当天不算逾期，过了当天零点（次日 00:00）才逾期。
     */
    private static Due resolveDue(Object dueTime, Object dueDate) {
        if (dueTime instanceof LocalDateTime dateTime) {
            return new Due(dateTime.atZone(ZONE).toInstant().toEpochMilli(), false);
        }
        if (dueTime instanceof java.sql.Timestamp timestamp) {
            return new Due(timestamp.toLocalDateTime().atZone(ZONE).toInstant().toEpochMilli(), false);
        }
        if (dueDate instanceof LocalDate date) {
            return new Due(date.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli(), true);
        }
        if (dueDate instanceof java.sql.Date date) {
            return new Due(date.toLocalDate().plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli(), true);
        }
        return new Due(null, Boolean.FALSE);
    }

    private static String execStatusLabel(Integer status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case 0 -> "未开始";
            case 1 -> "进行中";
            case 2 -> "受阻";
            case 3 -> "已完成";
            case 4 -> "已取消";
            default -> "未知";
        };
    }

    // ==================== 采购待批复 ====================

    /**
     * 待我批复：只统计「我可见的组里、还没批复的采购单」。
     *
     * // 不复用采购分页的组过滤口径会漏掉子表 join，这里直接用子表 exists 判定。
     */
    private Long pendingProcurement(Long userId, List<Long> visibleDeptIds) {
        String deptClause = "";
        if (visibleDeptIds != null) {
            if (visibleDeptIds.isEmpty()) {
                deptClause = " AND 1 = 0";
            } else {
                StringBuilder sb = new StringBuilder(" AND p.id IN (SELECT procurement_id FROM foray_procurement_group"
                        + " WHERE deleted = 0 AND dept_id IN (");
                for (int i = 0; i < visibleDeptIds.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(visibleDeptIds.get(i));
                }
                deptClause = sb.append("))").toString();
            }
        }
        return count("SELECT COUNT(*) FROM foray_procurement p WHERE p.deleted = 0"
                + " AND p.leader_approval IS NULL" + deptClause);
    }

    // ==================== 本周考勤 ====================

    private ForayWorkbenchRespVO.WeekCard weekCard(Long userId) {
        LocalDate weekStart = ForayAttendanceCalculator.weekStartOf(LocalDate.now(ZONE));
        ForayAttendanceWeekDO row = weekMapper.selectByUserAndWeek(userId, weekStart);
        ForayWorkbenchRespVO.WeekCard card = new ForayWorkbenchRespVO.WeekCard();
        card.setWeekStart(weekStart.toString());
        if (row == null) {
            card.setSettled(false);
            card.setHours(null);
            card.setOk(false);
            card.setOnLeave(false);
            card.setAnomalyCount(0);
            return card;
        }
        card.setSettled(true);
        BigDecimal hours = row.getHours();
        card.setHours(hours);
        card.setOnLeave(Boolean.TRUE.equals(row.getOnLeave()));
        card.setOk(Boolean.TRUE.equals(row.getOk()));
        card.setAnomalyCount(row.getAnomalyCount() == null ? 0 : row.getAnomalyCount());
        return card;
    }

    // ==================== 群体风险 ====================

    /**
     * 群体风险：直接取未解决 issue 的分组计数。
     *
     * <p>它与数据质量页共用同一张账本，因此「工作台提示 3 条人员待确认」与
     * 「质量页人员待确认 = 3」天然一致，不需要两边各自维护口径。
     */
    private List<ForayWorkbenchRespVO.QualityCell> risks() {
        List<ForayWorkbenchRespVO.QualityCell> cells = new ArrayList<>();
        for (ForayMigrationIssueKind kind : ForayMigrationIssueKind.values()) {
            long count;
            try {
                count = issueService.listUnresolved(kind).size();
            } catch (RuntimeException ex) {
                log.warn("[risks] 统计 {} 失败", kind.getCode(), ex);
                count = 0;
            }
            if (count == 0) {
                continue;
            }
            ForayWorkbenchRespVO.QualityCell cell = new ForayWorkbenchRespVO.QualityCell();
            cell.setKind(kind.getCode());
            cell.setKindLabel(kind.getLabel());
            cell.setCount(count);
            cell.setHint(hintOf(kind));
            cells.add(cell);
        }
        return cells;
    }

    private static String hintOf(ForayMigrationIssueKind kind) {
        return switch (kind) {
            case USER_UNMATCHED -> "旧花名册里有人对不上账号，需要绑定或新建停用账号";
            case INVALID_LINK -> "有记录指向已删除或未迁移的目标";
            case UNKNOWN_ENUM -> "旧值不在字典里，需要补别名或人工归一";
            case CHECKSUM_DRIFT -> "源数据在两次导入之间被改过，需要确认以哪份为准";
            case ROW_COUNT_MISMATCH -> "某张表的源记录数与落库数不守恒";
            case AMOUNT_MISMATCH -> "采购金额与按单价×数量重算的结果不一致";
            case DATA_ISSUE -> "旧数据被标了非法，已落库但需要人工复核";
            case DROPPED -> "人工确认不迁移的记录";
            case OTHER -> "其他需要在迁移日志里排查的问题";
        };
    }

    // ==================== 工具 ====================

    private static String overdueClause(LocalDateTime now) {
        return " AND ((t.due_time IS NOT NULL AND t.due_time < '" + ts(now) + "')"
                + " OR (t.due_time IS NULL AND t.due_date IS NOT NULL AND t.due_date < '" + now.toLocalDate() + "'))";
    }

    private static String dueSoonClause(LocalDateTime now, LocalDateTime soon) {
        return " AND ((t.due_time IS NOT NULL AND t.due_time >= '" + ts(now) + "' AND t.due_time < '" + ts(soon) + "')"
                + " OR (t.due_time IS NULL AND t.due_date IS NOT NULL AND t.due_date >= '" + now.toLocalDate()
                + "' AND t.due_date < '" + soon.toLocalDate() + "'))";
    }

    private static String ts(LocalDateTime value) {
        return value.withNano(0).toString().replace('T', ' ');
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

    private static Long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    private static Integer asInt(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

}