package cn.foray.oa.server.controller.admin.migration.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 迁移未解决条目的明细（供人工签认）。
 *
 * <p>为什么不复用数据质量页的分组：分组回答「哪一类问题最多」，
 * 签认要回答「这一条具体是什么、我要怎么处理」。两者粒度不同，混在一个 VO 里
 * 前端就得在两种形状之间分支，读代码的人也会以为它们是同一件事。
 */
@Data
@Schema(description = "管理后台 - 迁移未解决条目明细")
public class ForayMigrationIssueRespVO {

    @Schema(description = "条目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "118")
    private Long id;

    @Schema(description = "旧表名", example = "roster")
    private String legacyTable;

    @Schema(description = "旧记录编号", example = "recros-003")
    private String legacyId;

    @Schema(description = "问题类型", example = "user_unmatched")
    private String kind;

    @Schema(description = "问题说明")
    private String detail;

    @Schema(description = "目标表")
    private String targetTable;

    @Schema(description = "目标行主键")
    private Long targetId;

    @Schema(description = "最后出现该问题的批次号")
    private String batchNo;

    @Schema(description = "是否已签认")
    private Boolean resolved;

    @Schema(description = "签认说明")
    private String resolveNote;

}