package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.module.core.business.ForayAcceptResultEnum;
import cn.foray.oa.module.core.business.ForayPriorityEnum;
import cn.foray.oa.module.core.business.ForayTaskStatusEnum;
import cn.foray.oa.module.core.business.ForayTimePrecisionEnum;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskDO;
import cn.foray.oa.server.dal.dataobject.task.ForayTaskExtraProjectDO;
import cn.foray.oa.server.dal.mysql.task.ForayTaskExtraProjectMapper;
import cn.foray.oa.server.dal.mysql.task.ForayTaskMapper;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import cn.foray.oa.server.service.migration.LegacyLookup;
import cn.foray.oa.server.service.migration.MigrationContext;
import cn.foray.oa.server.service.migration.MigrationTableHandler;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import cn.foray.oa.server.service.support.ForayGroupResolver;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * tasks → foray_task（外加子表 foray_task_extra_project）。
 *
 * <p>这是迁移里最重的一张表，四个坑全在这里（docs/stage0-field-mapping.md §2.2）：
 * <ol>
 *   <li><b>多项目</b>：旧表「所属项目」是多选，新库只能有一个 {@code project_id}。
 *       约定取 record_id 最小的那个当主项目（稳定、可复现），其余全部进附加项目子表——
 *       一份都不能丢，否则按项目统计完成率会漏计；</li>
 *   <li><b>待验收别名</b>：旧值「待验收」不是执行态，它是「已完成但还没人签字」，
 *       迁移后必须落 {@code exec_status=1} 且 {@code accept_result=NULL}；</li>
 *   <li><b>截止精度</b>：纯日期只写 {@code due_date}，精确时刻只写 {@code due_time}，
 *       两列同时非空会让「72 小时临期」算出两个答案；</li>
 *   <li><b>_invalid 记录</b>：旧系统自己判过不合法的记录照样迁，落库后记 {@code data_issue}。</li>
 * </ol>
 */
@Slf4j
@Component
public class TaskMigrationHandler implements MigrationTableHandler {

    @Resource
    private ForayTaskMapper taskMapper;

    @Resource
    private ForayTaskExtraProjectMapper taskExtraProjectMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private LegacyLookup legacyLookup;

    @Resource
    private ForayGroupResolver groupResolver;

    @Override
    public LegacyTable table() {
        return LegacyTable.TASKS;
    }

    @Override
    public int expectedTargetCount(LegacyRecord record) {
        // 一条事项至少一条主记录，多项目时额外落子表
        return 1 + Math.max(0, reader.linkIds(record.cell("project")).size() - 1);
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String name = reader.text(record, "name");
        if (name == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "事项名称为空，无法落库");
            ctx.countDropped();
            return null;
        }

        Long ownerDeptId = groupResolver.resolveFirstDeptId(reader.allTexts(record.cell("owner_group")));
        ForayTaskDO existing = legacyLookup.findTaskByNameAndDept(name, ownerDeptId);
        if (existing != null) {
            syncExtraProjects(existing.getId(), record, ctx);
            ctx.countReused();
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        ForayTaskDO row = new ForayTaskDO();
        row.setName(name);
        row.setDescription(reader.text(record, "desc"));
        row.setOwnerDeptId(ownerDeptId);
        row.setBlockerNote(reader.text(record, "blocker_note"));

        applyProject(row, record, ctx, legacyId);
        applyStatus(row, record, ctx, legacyId);
        applyPriority(row, record, ctx, legacyId);
        applyDue(row, record, ctx, legacyId);

        // 只在插入时写来源列：复用分支（断点重跑命中的已有行）绝不能覆盖它，
        // 否则一条本来是新系统里手填的记录，会因为名字碰巧相同被改写成「迁移来的」。
        // 这个方向必须单向：来源是历史事实，只能由第一次写入时确定。
        row.setLegacyId(record.getRecordId());
        taskMapper.insert(row);
        ctx.countInserted();
        syncExtraProjects(row.getId(), record, ctx);

        if (record.isInvalid()) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), row.getId(),
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "旧系统标记为不合法：" + (record.getInvalidMessage() == null ? "(无说明)" : record.getInvalidMessage()));
        }
        ctx.putResolved(table().getLegacyTable(), legacyId, row.getId());
        return row.getId();
    }

    /**
     * 多项目：record_id 字典序最小者为主项目（旧导出顺序不稳定，用 id 排序才可复现）。
     */
    private void applyProject(ForayTaskDO row, LegacyRecord record, MigrationContext ctx, String legacyId) {
        List<String> projectIds = reader.linkIds(record.cell("project")).stream().sorted().toList();
        if (projectIds.isEmpty()) {
            return;
        }
        Long mainProjectId = ctx.getResolved(LegacyTable.PROJECTS.getLegacyTable(), projectIds.get(0));
        if (mainProjectId == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.INVALID_LINK.getCode(),
                    "主项目记录 " + projectIds.get(0) + " 未迁移成功，事项已保留但未挂项目");
        }
        row.setProjectId(mainProjectId);
        if (projectIds.size() > 1) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "事项关联了 " + projectIds.size() + " 个项目，主项目取 " + projectIds.get(0)
                            + "，其余进附加项目子表");
        }
    }

    /**
     * 子表同步：先按旧表当前值全量对齐，断点重跑不会累积脏行。
     */
    private void syncExtraProjects(Long taskId, LegacyRecord record, MigrationContext ctx) {
        List<String> projectIds = reader.linkIds(record.cell("project")).stream().sorted().toList();
        if (projectIds.size() <= 1) {
            return;
        }
        for (String legacyProjectId : projectIds.subList(1, projectIds.size())) {
            Long projectId = ctx.getResolved(LegacyTable.PROJECTS.getLegacyTable(), legacyProjectId);
            if (projectId == null || legacyLookup.hasTaskExtraProject(taskId, projectId)) {
                continue;
            }
            ForayTaskExtraProjectDO extra = new ForayTaskExtraProjectDO();
            extra.setTaskId(taskId);
            extra.setProjectId(projectId);
            taskExtraProjectMapper.insert(extra);
        }
    }

    /**
     * 执行状态与验收结论：两列配合才是完整语义（见 {@link ForayTaskStatusEnum} 类注释的表）。
     */
    private void applyStatus(ForayTaskDO row, LegacyRecord record, MigrationContext ctx, String legacyId) {
        String rawExec = reader.text(record, "exec_status");
        String rawAccept = reader.text(record, "accept_result");

        if ("待验收".equals(rawExec)) {
            row.setExecStatus(ForayTaskStatusEnum.IN_PROGRESS.getValue());
            row.setAcceptResult(null);
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "执行状态「待验收」已归一为 exec_status=1 且验收结论为空（等待走审批）");
            return;
        }

        ForayTaskStatusEnum exec = parseExecStatus(rawExec);
        if (rawExec != null && exec == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "执行状态「" + rawExec + "」无法识别，已按「未开始」迁移");
            exec = ForayTaskStatusEnum.NOT_STARTED;
        }
        row.setExecStatus((exec == null ? ForayTaskStatusEnum.NOT_STARTED : exec).getValue());

        ForayAcceptResultEnum accept = parseAcceptResult(rawAccept);
        if (rawAccept != null && accept == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "验收结论「" + rawAccept + "」无法识别，已置空");
        }
        row.setAcceptResult(accept == null ? null : accept.getValue());
        reconcileCompletion(row, ctx, legacyId);
    }

    /**
     * 让「完成判定」与「验收结论」互相对得上（plan.md:36 与 §9「状态与验收不一致」）。
     *
     * <p>旧库里这两个字段是手工填的两个下拉框，没人保证它们一致：真实样本里就有
     * 「执行状态=进行中 + 验收结论=通过」。原样迁进去会在新系统里长成一条
     * exec_status=1 而 final_status=3 的事项——看板按「已完成」统计它，
     * 事项列表却把它列在「进行中」里，同一张表两个答案。
     *
     * <p>以验收结论为准，因为 plan.md:36 写死了「只有验收结论=通过才算完成，不是勾选」，
     * 验收结论是走过审批流留下的事实，执行状态只是人随手改的标记。三条归一：
     * <ul>
     *   <li>验收=通过 → 执行状态必为已完成；</li>
     *   <li>验收=退回/取消 → 执行状态不能是已完成（退回的活还没完）；</li>
     *   <li>验收为空但执行状态=已完成 → 那是「勾了完成但没走验收」，按 plan.md 不算完成，
     *       打回进行中并记一条待办清单。</li>
     * </ul>
     *
     * <p>凡是动过原值的都记 issue：迁移的口径是「可疑就报出来给人看」，不是悄悄改完就算。
     */
    private void reconcileCompletion(ForayTaskDO row, MigrationContext ctx, String legacyId) {
        Integer accept = row.getAcceptResult();
        Integer exec = row.getExecStatus();
        if (exec == null) {
            return;
        }
        if (accept != null && accept == ForayAcceptResultEnum.PASSED.getValue()
                && exec != ForayTaskStatusEnum.DONE.getValue()) {
            row.setExecStatus(ForayTaskStatusEnum.DONE.getValue());
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "验收结论=通过但执行状态为 " + exec + "，已按完成判定归一为已完成");
            return;
        }
        if (accept != null && accept != ForayAcceptResultEnum.PASSED.getValue()
                && exec == ForayTaskStatusEnum.DONE.getValue()) {
            row.setExecStatus(ForayTaskStatusEnum.IN_PROGRESS.getValue());
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "执行状态=已完成但验收结论为 " + accept + "（非通过），已按完成判定打回进行中");
            return;
        }
        if (accept == null && exec == ForayTaskStatusEnum.DONE.getValue()) {
            row.setExecStatus(ForayTaskStatusEnum.IN_PROGRESS.getValue());
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "执行状态=已完成但从未提交验收，按「只有验收通过才算完成」打回进行中，需补走审批");
        }
    }

    private void applyPriority(ForayTaskDO row, LegacyRecord record, MigrationContext ctx, String legacyId) {
        String raw = reader.text(record, "priority");
        ForayPriorityEnum priority = raw == null ? ForayPriorityEnum.DEFAULT : ForayPriorityEnum.of(raw);
        if (raw != null && !priority.getValue().equals(raw)) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "优先级「" + raw + "」无法识别，已按 " + priority.getValue() + " 迁移");
        }
        row.setPriority(priority.getValue());
    }

    /**
     * 截止时间：按精度落到 date 或 time 其中一列。
     */
    private void applyDue(ForayTaskDO row, LegacyRecord record, MigrationContext ctx, String legacyId) {
        LocalDateTime due = reader.dateTime(record, "due");
        if (due == null) {
            return;
        }
        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(reader.integer(record, "due_precision"));
        if (precision == ForayTimePrecisionEnum.DATE_ONLY) {
            row.setDueDate(due.toLocalDate());
            row.setDuePrecision(ForayTimePrecisionEnum.DATE_ONLY.getValue());
            return;
        }
        // 精度是「精确时刻」但时间戳正好落在 00:00 时，按纯日期处理更符合直觉
        if (due.toLocalTime().equals(java.time.LocalTime.MIDNIGHT) && reader.text(record, "due_precision") == null) {
            row.setDueDate(due.toLocalDate());
            row.setDuePrecision(ForayTimePrecisionEnum.DATE_ONLY.getValue());
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "截止时间未标注精度且落在 00:00，已按纯日期迁移");
            return;
        }
        row.setDueTime(due);
        row.setDuePrecision(precision.getValue());
    }

    /**
     * 旧执行态字样 → 枚举；无法识别返回 null。
     */
    public static ForayTaskStatusEnum parseExecStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        for (ForayTaskStatusEnum item : ForayTaskStatusEnum.values()) {
            if (item.getLabel().equals(trimmed) || String.valueOf(item.getValue()).equals(trimmed)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 旧验收结论字样 → 枚举；无法识别返回 null。
     */
    public static ForayAcceptResultEnum parseAcceptResult(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        for (ForayAcceptResultEnum item : ForayAcceptResultEnum.values()) {
            if (item.getLabel().equals(trimmed) || String.valueOf(item.getValue()).equals(trimmed)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 无主项目时按纯日期兜底的口径（供文档与测试引用）。
     */
    static LocalDate dateOnly(LocalDateTime time) {
        return time == null ? null : time.toLocalDate();
    }

}