package cn.foray.oa.server.controller.admin.migration.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 迁移报告响应：最近批次的表级计数与校验结论。
 *
 * <p>设计要点：报告只读 {@code foray_migration_batch}、{@code foray_legacy_id_map}、
 * {@code foray_migration_issue} 三张账本表，不重新跑迁移；
 * 因此「报告显示收口」等价于「账本里未解决条目为 0」，与出口条件逐条对得上。
 */
@Schema(description = "管理后台 - Foray 迁移报告 Response VO")
@Data
public class ForayMigrationReportRespVO {

    @Schema(description = "批次号；没有任何批次时为 null")
    private String batchNo;

    @Schema(description = "是否收口（失败 0 条且未解决 0 条）")
    private Boolean settled;

    @Schema(description = "本批次未解决的人工确认条目数")
    private Long unresolvedIssues;

    @Schema(description = "本批次映射总行数")
    private Long mappedRows;

    @Schema(description = "本批次失败条数合计")
    private Long failedRows;

    @Schema(description = "表级明细")
    private List<TableReport> tables;

    @Schema(description = "未解决条目分页（最多 50 条，完整清单走质量接口）")
    private List<IssueRow> issues;

    @Schema(description = "统计时刻（epoch 毫秒）", example = "1798761600000")
    private Long sampledAt;

    @Schema(description = "管理后台 - 表级明细")
    @Data
    public static class TableReport implements Serializable {

        @Schema(description = "旧表编号，如 projects")
        private String legacyTable;

        @Schema(description = "旧表中文名")
        private String legacyTableLabel;

        @Schema(description = "目标表名")
        private String targetTable;

        @Schema(description = "源记录数")
        private Integer sourceCount;

        @Schema(description = "成功条数")
        private Integer successCount;

        @Schema(description = "失败条数")
        private Integer failedCount;

        @Schema(description = "跳过条数（dropped）")
        private Integer droppedCount;

        @Schema(description = "新插入行数")
        private Integer insertedCount;

        @Schema(description = "复用已有行数")
        private Integer updatedCount;

        @Schema(description = "本表产生的问题条目数")
        private Integer issueCount;

        @Schema(description = "迁移前目标表行数")
        private Long beforeRows;

        @Schema(description = "迁移后目标表行数")
        private Long afterRows;

        @Schema(description = "行数守恒：成功 + 跳过 = 源记录数")
        private Boolean conserved;

        @Schema(description = "批次状态：1 进行中 / 2 成功 / 3 有失败")
        private Integer status;

        @Schema(description = "本表开始时间")
        private java.time.LocalDateTime startedAt;

        @Schema(description = "本表结束时间")
        private java.time.LocalDateTime finishedAt;
    }

    @Schema(description = "管理后台 - 未解决条目行")
    @Data
    public static class IssueRow implements Serializable {

        @Schema(description = "旧表编号")
        private String legacyTable;

        @Schema(description = "旧记录编号")
        private String legacyId;

        @Schema(description = "问题种类")
        private String kind;

        @Schema(description = "明细说明")
        private String detail;
    }

}