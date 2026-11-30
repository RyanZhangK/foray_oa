package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationQualityRespVO;
import cn.foray.oa.server.dal.dataobject.migration.ForayMigrationIssueDO;
import cn.foray.oa.server.dal.mysql.migration.ForayMigrationIssueMapper;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 数据质量实现：七条口径全部走 SQL 计数。
 *
 * <p>为什么不用 MyBatis-Plus 的 {@code selectList} 再在内存里过滤：
 * 质量页是「全量扫描」型接口，数据量随赛季线性增长，
 * 把几万行事项读到 JVM 里只为算一个 count 是纯浪费；
 * 这里每条口径都是一句 {@code SELECT COUNT(*)}，走索引即可。
 *
 * <p>可见组过滤通过 {@code visibleDeptIds == null} 表示「全部」，
 * 由 SQL 片段拼装，不使用的条件不拼进去——避免出现 {@code dept_id IN ()} 这种必然查不到数据的退化。
 */
@Slf4j
@Service
public class ForayMigrationQualityServiceImpl implements ForayMigrationQualityService {

    /**
     * 考勤周时长上限（小时）。超过这个值的周汇总几乎一定是打卡时间写错或跨周拆分错了。
     *
     * <p>阈值取 168 而不是「30 的两倍」之类：一整天最多 24 小时，一周 168 小时是物理上限，
     * 超过它必然是脏数据，与达标线无关。
     */
    public static final int WEEK_HOURS_CEILING = 168;

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Resource
    private ForayMigrationIssueMapper issueMapper;

    @Override
    public ForayMigrationQualityRespVO getQuality() {
        return getQuality(null);
    }

    @Override
    public ForayMigrationQualityRespVO getQuality(List<Long> visibleDeptIds) {
        ForayMigrationQualityRespVO resp = new ForayMigrationQualityRespVO();
        List<ForayMigrationQualityRespVO.Check> checks = new ArrayList<>();

        checks.add(check("missing_owner", "缺负责组",
                countMissingOwner(visibleDeptIds),
                "项目或事项没有主责组，迁移后不会出现在任何组的列表里"));
        checks.add(check("missing_due", "缺截止时间",
                countMissingDue(visibleDeptIds),
                "未完成事项没有截止边界，无法进入临期与逾期统计"));
        checks.add(check("status_accept_conflict", "状态与验收不一致",
                countStatusAcceptConflict(visibleDeptIds),
                "执行状态已是已完成但验收未通过，或验收已通过但执行状态不是已完成"));
        checks.add(check("end_before_start", "结束早于开始",
                countEndBeforeStart(visibleDeptIds),
                "项目计划或日程的结束时间早于开始时间"));
        checks.add(check("invalid_link", "失效关联",
                countInvalidLink(visibleDeptIds),
                "引用了已删除或未迁移的项目/里程碑/事项"));
        checks.add(check("attachment_pending", "附件待重传",
                countAttachmentPending(),
                "旧附件只迁了元数据，二进制需要在接入飞书后重新拉取"));
        checks.add(check("week_hours_out_of_range", "考勤周时长越界",
                countWeekHoursOutOfRange(visibleDeptIds),
                "周汇总时长超过一周物理上限或为负数"));

        resp.setChecks(checks);
        resp.setUnresolvedIssues(issueMapper.countUnresolved());
        resp.setResolvedIssues(issueMapper.countResolved());
        resp.setIssues(groupIssues(issueMapper.selectUnresolvedList()));
        resp.setSampledAt(System.currentTimeMillis());
        return resp;
    }

    // ==================== 七条口径 ====================

    private long countMissingOwner(List<Long> visible) {
        long projects = count("SELECT COUNT(*) FROM foray_project WHERE deleted = 0 AND owner_dept_id IS NULL" + deptClause("owner_dept_id", visible));
        long tasks = count("SELECT COUNT(*) FROM foray_task WHERE deleted = 0 AND owner_dept_id IS NULL" + deptClause("owner_dept_id", visible));
        long procurement = count("SELECT COUNT(*) FROM foray_procurement p WHERE p.deleted = 0 AND NOT EXISTS ("
                + "SELECT 1 FROM foray_procurement_group g WHERE g.deleted = 0 AND g.procurement_id = p.id)" + deptClause("p", visible));
        return projects + tasks + procurement;
    }

    private long countMissingDue(List<Long> visible) {
        return count("SELECT COUNT(*) FROM foray_task"
                + " WHERE deleted = 0 AND due_time IS NULL AND due_date IS NULL"
                + " AND (accept_result IS NULL OR accept_result <> 1)"
                + " AND exec_status <> 4"
                + deptClause("owner_dept_id", visible));
    }

    private long countStatusAcceptConflict(List<Long> visible) {
        long doneButNotPassed = count("SELECT COUNT(*) FROM foray_task"
                + " WHERE deleted = 0 AND exec_status = 3 AND (accept_result IS NULL OR accept_result <> 1)"
                + deptClause("owner_dept_id", visible));
        long passedButNotDone = count("SELECT COUNT(*) FROM foray_task"
                + " WHERE deleted = 0 AND accept_result = 1 AND exec_status <> 3"
                + deptClause("owner_dept_id", visible));
        return doneButNotPassed + passedButNotDone;
    }

    private long countEndBeforeStart(List<Long> visible) {
        long projects = count("SELECT COUNT(*) FROM foray_project"
                + " WHERE deleted = 0 AND plan_start IS NOT NULL AND plan_end IS NOT NULL AND plan_end < plan_start"
                + deptClause("owner_dept_id", visible));
        // 日程没有组维度，只按「全组可见」时计入，避免组员看到别人组的日程问题
        long schedules = visible == null ? count("SELECT COUNT(*) FROM foray_schedule"
                + " WHERE deleted = 0 AND start_time IS NOT NULL AND end_time IS NOT NULL AND end_time < start_time") : 0;
        return projects + schedules;
    }

    private long countInvalidLink(List<Long> visible) {
        long tasks = count("SELECT COUNT(*) FROM foray_task t"
                + " WHERE t.deleted = 0 AND t.project_id IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM foray_project p WHERE p.id = t.project_id AND p.deleted = 0)"
                + deptClause("t.owner_dept_id", visible));
        long milestones = count("SELECT COUNT(*) FROM foray_milestone m"
                + " WHERE m.deleted = 0 AND m.project_id IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM foray_project p WHERE p.id = m.project_id AND p.deleted = 0)");
        return tasks + milestones;
    }

    /**
     * 附件待重传口径：旧附件迁过来只有 {@code legacy_name}（原飞书的文件名），
     * {@code file_id} 还空着——二进制要在接入飞书之后按 legacy_name 重新拉取上传，
     * 拉完才有 file_id。所以「待重传」= 有 legacy_name 但没有 file_id。
     */
    private long countAttachmentPending() {
        return count("SELECT COUNT(*) FROM foray_procurement_file"
                + " WHERE deleted = 0 AND legacy_name IS NOT NULL AND legacy_name <> '' AND file_id IS NULL");
    }

    private long countWeekHoursOutOfRange(List<Long> visible) {
        return count("SELECT COUNT(*) FROM foray_attendance_week w"
                + " WHERE w.deleted = 0 AND (w.hours > " + WEEK_HOURS_CEILING + " OR w.hours < 0)"
                + deptClause("w", visible));
    }

    // ==================== 工具 ====================

    private ForayMigrationQualityRespVO.Check check(String key, String label, long count, String hint) {
        ForayMigrationQualityRespVO.Check c = new ForayMigrationQualityRespVO.Check();
        c.setKey(key);
        c.setLabel(label);
        c.setCount(count);
        c.setPassed(count == 0);
        return c;
    }

    /**
     * 组过滤片段。
     *
     * @param column 列名（可带表别名前缀）
     * @param visible 可见部门集合；{@code null} 表示全部组可见，不加条件
     */
    private static String deptClause(String column, List<Long> visible) {
        if (visible == null) {
            return "";
        }
        if (visible.isEmpty()) {
            // 一个组都不可见：必须必然查不到，绝不能退化成「查全部」
            return " AND 1 = 0";
        }
        StringBuilder sb = new StringBuilder(" AND ").append(column).append(" IN (");
        for (int i = 0; i < visible.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(visible.get(i));
        }
        return sb.append(')').toString();
    }

    private long count(String sql) {
        try {
            Long value = jdbcTemplate.queryForObject(sql, Long.class);
            return value == null ? 0 : value;
        } catch (RuntimeException ex) {
            // 质量页是观测接口：某条口径查不动（比如表还没建）不应该让整个接口 500，
            // 记 warn 并返回 -1 让前端显示「未知」，比假装 0（=通过）安全得多。
            log.warn("[quality] 统计失败，返回 -1: {}", sql, ex);
            return -1;
        }
    }

    /**
     * 按 kind 分组统计未解决条目。
     */
    private List<ForayMigrationQualityRespVO.IssueGroup> groupIssues(List<ForayMigrationIssueDO> rows) {
        Map<String, Long> counts = new TreeMap<>();
        for (ForayMigrationIssueKind kind : ForayMigrationIssueKind.values()) {
            counts.put(kind.getCode(), 0L);
        }
        if (rows != null) {
            for (ForayMigrationIssueDO row : rows) {
                if (Boolean.TRUE.equals(row.getResolved())) {
                    continue;
                }
                counts.merge(row.getKind(), 1L, Long::sum);
            }
        }
        List<ForayMigrationQualityRespVO.IssueGroup> groups = new ArrayList<>();
        for (Map.Entry<String, Long> entry : counts.entrySet()) {
            if (entry.getValue() == 0L) {
                continue;
            }
            ForayMigrationQualityRespVO.IssueGroup group = new ForayMigrationQualityRespVO.IssueGroup();
            group.setKind(entry.getKey());
            group.setKindLabel(labelOf(entry.getKey()));
            group.setCount(entry.getValue());
            groups.add(group);
        }
        return groups;
    }

    private static String labelOf(String kind) {
        for (ForayMigrationIssueKind value : ForayMigrationIssueKind.values()) {
            if (value.getCode().equals(kind)) {
                return value.getLabel();
            }
        }
        return kind;
    }

}
