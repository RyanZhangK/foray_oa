package cn.foray.oa.server.service.migration.handler;

import cn.foray.oa.module.core.business.ForayScheduleStatusEnum;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleDO;
import cn.foray.oa.server.dal.mysql.schedule.ForayScheduleMapper;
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

import java.time.LocalDateTime;
import java.util.List;

/**
 * schedule → foray_schedule。
 *
 * <p>旧日程表的状态列用的是「待进行 / 进行中 / 已结束」这种**展示态**，
 * 新库只有「正常 / 已取消」两个落库值，展示态由时间推导（docs/stage0-field-mapping.md §2.4）。
 * 所以迁移时这一列必须归一，否则「待进行」会被当成未知值落到默认「正常」——看起来没错，
 * 但等于悄悄丢掉了原始信息，排查时要能一眼看出做过归一。
 */
@Slf4j
@Component
public class ScheduleMigrationHandler implements MigrationTableHandler {

    /**
     * 旧表没填类型时的默认值。
     */
    private static final String DEFAULT_KIND = "其他";

    @Resource
    private ForayScheduleMapper scheduleMapper;

    @Resource
    private ForayLegacyFieldReader reader;

    @Resource
    private LegacyLookup legacyLookup;

    @Override
    public LegacyTable table() {
        return LegacyTable.SCHEDULE;
    }

    @Override
    public Long migrate(LegacyRecord record, MigrationContext ctx) {
        String legacyId = record.getRecordId();
        String name = reader.text(record, "name");
        if (name == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "日程名称为空，无法落库");
            ctx.countDropped();
            return null;
        }

        LocalDateTime start = reader.dateTime(record, "start");
        LocalDateTime end = reader.dateTime(record, "end");
        if (start == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DROPPED.getCode(), "日程开始时间为空，无法落库");
            ctx.countDropped();
            return null;
        }
        if (end != null && end.isBefore(start)) {
            // 结束早于开始：保留原始两列，但记 issue —— 直接纠正会掩盖旧系统的数据错误
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.DATA_ISSUE.getCode(),
                    "日程结束时间早于开始时间：" + start + " → " + end);
        }

        ForayScheduleDO existing = legacyLookup.findScheduleByNameAndStart(name, start);
        if (existing != null) {
            ctx.countReused();
            ctx.putResolved(table().getLegacyTable(), legacyId, existing.getId());
            return existing.getId();
        }

        ForayScheduleDO row = new ForayScheduleDO();
        row.setName(name);
        row.setStartTime(start);
        row.setEndTime(end);
        row.setAllDay(Boolean.TRUE.equals(reader.bool(record, "all_day")));
        row.setKind(defaultIfBlank(reader.text(record, "kind"), DEFAULT_KIND));
        row.setLocation(reader.text(record, "location"));
        row.setDescription(reader.text(record, "desc"));
        row.setStatus(resolveStatus(reader.text(record, "status"), legacyId, ctx));

        List<String> projectIds = reader.linkIds(record.cell("project"));
        if (!projectIds.isEmpty()) {
            Long projectId = ctx.getResolved(LegacyTable.PROJECTS.getLegacyTable(), projectIds.get(0));
            if (projectId == null) {
                ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                        ForayMigrationIssueKind.INVALID_LINK.getCode(),
                        "关联的项目记录 " + projectIds.get(0) + " 未迁移成功，日程已保留但未挂项目");
            }
            row.setProjectId(projectId);
        }

        // 只在插入时写来源列：复用分支（断点重跑命中的已有行）绝不能覆盖它，
        // 否则一条本来是新系统里手填的记录，会因为名字碰巧相同被改写成「迁移来的」。
        // 这个方向必须单向：来源是历史事实，只能由第一次写入时确定。
        row.setLegacyId(record.getRecordId());
        scheduleMapper.insert(row);
        ctx.countInserted();
        ctx.putResolved(table().getLegacyTable(), legacyId, row.getId());
        return row.getId();
    }

    /**
     * 展示态 → 落库态。只有「已取消」能落成 2，其余（待进行/进行中/已结束/未知）都是 1。
     */
    private int resolveStatus(String raw, String legacyId, MigrationContext ctx) {
        ForayScheduleStatusEnum status = normalize(raw);
        if (status == null) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "日程状态「" + raw + "」无法识别，已按「正常」迁移");
            return ForayScheduleStatusEnum.DEFAULT.getValue();
        }
        if (raw != null && !status.getLabel().equals(raw)) {
            ctx.addIssue(table().getLegacyTable(), legacyId, table().getTargetTable(), null,
                    ForayMigrationIssueKind.UNKNOWN_ENUM.getCode(),
                    "日程状态「" + raw + "」是展示态，已归一为「" + status.getLabel() + "」");
        }
        return status.getValue();
    }

    /**
     * 认旧门户的展示态与别名；无法识别返回 null（由调用方记 issue）。
     */
    public static ForayScheduleStatusEnum normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return ForayScheduleStatusEnum.DEFAULT;
        }
        String trimmed = raw.trim();
        return switch (trimmed) {
            case "正常", "待进行", "进行中", "已结束", "1" -> ForayScheduleStatusEnum.NORMAL;
            case "已取消", "取消", "2" -> ForayScheduleStatusEnum.CANCELLED;
            default -> null;
        };
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

}