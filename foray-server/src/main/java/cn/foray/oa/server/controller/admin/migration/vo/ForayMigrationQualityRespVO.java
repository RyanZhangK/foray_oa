package cn.foray.oa.server.controller.admin.migration.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 数据质量响应：七类问题清单 + 未解决人工确认条目。
 *
 * <p>口径来自 {@code docs/stage0-field-mapping.md} §5 与 {@code docs/stage0-id-mapping.md} §5，
 * 这里只做聚合与分页，不提供「一键修数据」这类写接口——修数据要么重新跑迁移、
 * 要么走业务接口，质量页只负责指出问题在哪里。
 */
@Schema(description = "管理后台 - Foray 数据质量 Response VO")
@Data
public class ForayMigrationQualityRespVO {

    @Schema(description = "七类质量检查结果")
    private List<Check> checks;

    @Schema(description = "未解决的迁移人工确认条目数（收口口径：必须为 0）")
    private Long unresolvedIssues;

    @Schema(description = "按 kind 分组的未解决条目数")
    private List<IssueGroup> issues;

    @Schema(description = "采样时刻，便于前端判断新鲜度")
    private Long sampledAt;

    @Schema(description = "已签认的条目数（与 unresolvedIssues 相加才是全部条目）")
    private Long resolvedIssues;

    @Schema(description = "管理后台 - 单项质量检查")
    @Data
    public static class Check implements Serializable {

        @Schema(description = "检查项标识，小写下划线")
        private String key;

        @Schema(description = "检查项名称")
        private String label;

        @Schema(description = "命中数量")
        private Long count;

        @Schema(description = "是否通过（count 为 0 即通过）")
        private Boolean passed;
    }

    @Schema(description = "管理后台 - 未解决条目分组")
    @Data
    public static class IssueGroup implements Serializable {

        @Schema(description = "问题种类")
        private String kind;

        @Schema(description = "问题种类中文名")
        private String kindLabel;

        @Schema(description = "条目数")
        private Long count;
    }

}