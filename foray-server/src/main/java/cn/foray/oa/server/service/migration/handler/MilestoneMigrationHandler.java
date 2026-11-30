package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.module.core.business.ForayMilestoneVisibilityEnum;
import cn.foray.oa.module.core.business.ForayTimePrecisionEnum;
import cn.foray.oa.server.dal.dataobject.milestone.ForayMilestoneDO;
import cn.foray.oa.server.dal.mysql.milestone.ForayMilestoneMapper;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.foray.oa.server.service.migration.ForayMigrationIssueKind;
import cn.foray.oa.server.service.migration.LegacyLookup;
import cn.foray.oa.server.service.migration.MigrationContext;
import cn.foray.oa.server.service.migration.MigrationTableHandler;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * milestones → foray_milestone。
 *
 * <p>要点（docs/stage0-field-mapping.md §2.3）：
 * <ul>
 *   <li>时间精度决定落哪一列：纯日期只写 {@code target_date}，精确时刻只写 {@code target_time}，
 *       两列都写会让「按天排序」和「按时刻排序」出现两种口径；</li>
 *   <li>关联项目解析失败时 {@code project_id} 置空并记 {@code invalid_link}，里程碑本身保留
 *       ——节点是团队知识，不能因为父记录缺失就消失。</li>
 * </ul>
 */
@Slf4j
@Component
public class MilestoneMigrationHandler implements MigrationTableHandler {

    /**
     * 旧表没填节点类型时的默认值，与阶段 1 建表注释一致。
     */
    private static final String DEFAULT_KIND = "关键检查";

    @Resource
    private ForayMilestoneMapper milestoneMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private LegacyLookup legacyLookup;

    @Override
    public LegacyTable table() {
        return LegacyTable.MILESTONES;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String name = reader.text(record, "name");
        if (name == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "里程碑名称为空，无法落库");
            ctx.countDropped();
            return null;
        }

        // 先解析项目：解析失败的问题必须在「按名称回查复用」之前记下来，
        // 否则第二次跑命中复用分支直接返回，关联失效就被静默吞掉了
        Long projectId = resolveProject(record, ctx, legacyId);
        ForayMilestoneDO existing = legacyLookup.findMilestoneByNameAndProject(name, projectId);
        if (existing != null) {
            ctx.countReused();
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        ForayMilestoneDO row = new ForayMilestoneDO();
        row.setName(name);
        row.setProjectId(projectId);
        row.setKind(defaultIfBlank(reader.text(record, "kind"), DEFAULT_KIND));
        row.setDescription(reader.text(record, "desc"));

        ForayTimePrecisionEnum precision = ForayTimePrecisionEnum.of(reader.integer(record, "target_precision"));
        LocalDateTime targetTime = reader.dateTime(record, "target");
        if (targetTime == null) {
            // 没有目标时间：落成「纯日期 + 空」而不是 NULL 时刻，列表排序才不会炸
            precision = ForayTimePrecisionEnum.DATE_ONLY;
        } else if (precision == ForayTimePrecisionEnum.DATE_ONLY) {
            LocalDate day = targetTime.toLocalDate();
            row.setTargetDate(day);
            targetTime = null;
        }
        if (targetTime != null) {
            row.setTargetTime(targetTime);
        }
        row.setTimePrecision(precision.getValue());

        String rawVisibility = reader.text(record, "visibility");
        ForayMilestoneVisibilityEnum visibility = rawVisibility == null
                ? ForayMilestoneVisibilityEnum.VISIBLE : parseVisibility(rawVisibility);
        if (rawVisibility != null && !visibility.getLabel().equals(rawVisibility)) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "展示状态「" + rawVisibility + "」无法识别，已按「" + visibility.getLabel() + "」迁移");
        }
        row.setVisibility(visibility.getValue());

        // 只在插入时写来源列：复用分支（断点重跑命中的已有行）绝不能覆盖它，
        // 否则一条本来是新系统里手填的记录，会因为名字碰巧相同被改写成「迁移来的」。
        // 这个方向必须单向：来源是历史事实，只能由第一次写入时确定。
        row.setLegacyId(record.getRecordId());
        milestoneMapper.insert(row);
        ctx.countInserted();
        // 立刻进解析缓存：后续日程/事项若引用里程碑，才解析得到（也是幂等重跑的一致性来源）
        ctx.putResolved(table().getLegacyTable(), legacyId, row.getId());
        return row.getId();
    }

    private ForayMilestoneVisibilityEnum parseVisibility(String raw) {
        for (ForayMilestoneVisibilityEnum item : ForayMilestoneVisibilityEnum.values()) {
            if (item.getLabel().equals(raw) || String.valueOf(item.getValue()).equals(raw)) {
                return item;
            }
        }
        return ForayMilestoneVisibilityEnum.VISIBLE;
    }

    /**
     * 旧里程碑的「所属项目」是关联列，取第一个 record_id 换成本库主键。
     */
    private Long resolveProject(LegacyRecord record, MigrationContext ctx, String legacyId) {
        List<String> projectIds = reader.linkIds(record.cell("project"));
        if (projectIds.isEmpty()) {
            return null;
        }
        String first = projectIds.get(0);
        Long projectId = ctx.getResolved(LegacyTable.PROJECTS.getLegacyTable(), first);
        if (projectId == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.INVALID_LINK.getCode(),
                    "关联的项目记录 " + first + " 未迁移成功，里程碑已保留但未挂项目");
        }
        return projectId;
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

}