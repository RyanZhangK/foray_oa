package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.server.dal.dataobject.project.ForayProjectCollabDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectDO;
import cn.foray.oa.server.dal.dataobject.project.ForayProjectOwnerDO;
import cn.foray.oa.server.dal.mysql.project.ForayProjectCollabMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectMapper;
import cn.foray.oa.server.dal.mysql.project.ForayProjectOwnerMapper;
import cn.foray.oa.module.core.business.ForayProjectStatusEnum;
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
import java.util.List;

/**
 * projects → foray_project。
 *
 * <p>旧表里最容易出错的三件事，这里逐条处理（docs/stage0-field-mapping.md §2.1）：
 * <ol>
 *   <li><b>空名称</b>：旧表允许空名，新库 name 非空 → 落「(未命名)」并记 {@code data_issue}，不丢弃；</li>
 *   <li><b>未知状态</b>：旧值「延期」这种选项名不在四态里 → 落默认「筹备中」并记 {@code unknown_enum}；</li>
 *   <li><b>纯日期</b>：旧表的时间戳按北京时区取日历日，绝不让「3 月 2 日」因为时区差变成 3 月 1 日。</li>
 * </ol>
 */
@Slf4j
@Component
public class ProjectMigrationHandler implements MigrationTableHandler {

    /**
     * 空名称落库口径：与前端「新建项目未命名」保持同一个字符串，方便搜索。
     */
    public static final String UNNAMED = "(未命名)";

    @Resource
    private ForayProjectMapper projectMapper;

    @Resource
    private ForayProjectOwnerMapper projectOwnerMapper;

    @Resource
    private ForayProjectCollabMapper projectCollabMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private LegacyLookup legacyLookup;

    @Resource
    private ForayGroupResolver groupResolver;

    @Override
    public LegacyTable table() {
        return LegacyTable.PROJECTS;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String rawName = reader.text(record, "name");
        String name = rawName == null ? UNNAMED : rawName;
        if (rawName == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(), "项目名称为空，已迁移为「" + UNNAMED + "」");
        }

        Long ownerDeptId = groupResolver.resolveFirstDeptId(reader.allTexts(record.cell("owner_group")));
        if (ownerDeptId == null && reader.firstText(record.cell("owner_group")) != null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "无法识别的组别：" + reader.firstText(record.cell("owner_group")));
        }

        String rawStatus = reader.text(record, "status");
        ForayProjectStatusEnum status = rawStatus == null
                ? ForayProjectStatusEnum.DEFAULT : ForayProjectStatusEnum.of(rawStatus);
        if (rawStatus != null && !status.getValue().equals(rawStatus)) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "项目状态「" + rawStatus + "」不是四态之一，已按「" + status.getValue() + "」迁移");
        }

        LocalDate planStart = reader.date(record, "plan_start");
        LocalDate planEnd = reader.date(record, "plan_end");
        if (planStart != null && planEnd != null && planEnd.isBefore(planStart)) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(), "计划结束早于开始：" + planStart + " → " + planEnd);
        }

        // 断点重跑窗口：业务行已写、映射未登记时按名称回查复用
        ForayProjectDO existing = legacyLookup.findProjectByName(name);
        if (existing != null) {
            syncChildRows(existing.getId(), record, ctx);
            ctx.countReused();
            // 复用的行也要进解析缓存：后面的里程碑/日程/事项全靠它挂项目，
            // 少了这一步会把「项目明明存在」误记成失效关联
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        ForayProjectDO row = new ForayProjectDO();
        row.setName(name);
        row.setDescription(reader.text(record, "desc"));
        row.setOwnerDeptId(ownerDeptId);
        row.setPlanStart(planStart);
        row.setPlanEnd(planEnd);
        row.setStatus(status.getValue());
        // 只在插入时写来源列：复用分支（断点重跑命中的已有行）绝不能覆盖它，
        // 否则一条本来是新系统里手填的记录，会因为名字碰巧相同被改写成「迁移来的」。
        // 这个方向必须单向：来源是历史事实，只能由第一次写入时确定。
        row.setLegacyId(record.getRecordId());
        projectMapper.insert(row);
        ctx.countInserted();
        syncChildRows(row.getId(), record, ctx);
        // 同上：新插入的行必须立刻可被后续表解析到
        ctx.putResolved(table().getLegacyTable(), legacyId, row.getId());
        return row.getId();
    }

    /**
     * 子表（负责人与协作组）按「先清后写」同步：旧表里这两列本来就是整列覆写语义。
     */
    private void syncChildRows(Long projectId, LegacyRecord record, MigrationContext ctx) {
        List<Long> ownerIds = groupResolver.resolveUserIds(reader.persons(record.cell("owners")));
        projectOwnerMapper.deleteByProjectId(projectId);
        for (Long userId : ownerIds) {
            ForayProjectOwnerDO owner = new ForayProjectOwnerDO();
            owner.setProjectId(projectId);
            owner.setUserId(userId);
            projectOwnerMapper.insert(owner);
        }

        List<Long> collabDeptIds = groupResolver.resolveDeptIds(reader.allTexts(record.cell("collab_group")));
        projectCollabMapper.deleteByProjectId(projectId);
        for (Long deptId : collabDeptIds) {
            ForayProjectCollabDO collab = new ForayProjectCollabDO();
            collab.setProjectId(projectId);
            collab.setDeptId(deptId);
            projectCollabMapper.insert(collab);
        }
    }

}