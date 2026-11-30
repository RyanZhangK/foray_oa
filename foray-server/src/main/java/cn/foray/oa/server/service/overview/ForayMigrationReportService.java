package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.migration.vo.ForayMigrationReportRespVO;

/**
 * 迁移报告 Service：把三张账本表拼成「这一轮迁移到底干了什么」。
 *
 * <p>只读接口。报告不重算任何业务数据，结论完全来自
 * {@code foray_migration_batch}（表级计数）、{@code foray_legacy_id_map}（映射行数）
 * 与 {@code foray_migration_issue}（未解决条目）。
 * 这样「报告说收口」与「账本里 unresolved = 0」是同一件事，不存在第二套口径。
 */
public interface ForayMigrationReportService {

    /**
     * 最近一个批次的报告；一次都没跑过时返回空报告（batchNo 为 null、settled 为 false）。
     */
    ForayMigrationReportRespVO getLatestReport();

    /**
     * 指定批次的报告；批次不存在时同样返回空报告，不抛异常。
     *
     * <p>为什么不存在不报错：迁移报告常被运维脚本轮询，
     * 第一次跑之前轮询到「还没跑过」是正常状态，不该是 500。
     */
    ForayMigrationReportRespVO getReport(String batchNo);

}