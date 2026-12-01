package cn.foray.oa.server.service.migration;

import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一次迁移运行的上下文：批次号 + 跨表解析结果 + 问题收集。
 *
 * <p>为什么需要它：事项表要引用「项目」，里程碑要引用「项目」，值日与采购要引用「人」。
 * 这些引用在旧表里是 record_id 或姓名文本，必须先由前面的表解析成新库主键，
 * 而解析不出来的那些**不能中断整批**——按 阶段 0 ID 映射 §3，
 * 匹配不上的人进人工确认清单、整行保留，而不是丢掉或令整批失败。
 *
 * <p>所以上下文承担三件事：
 * <ol>
 *   <li>记住「旧 record_id → 新主键」的已解析结果（同批内不重复查库）；</li>
 *   <li>收集待写入 {@code foray_migration_issue} 的问题（由运行器统一落库）；</li>
 *   <li>统计本批的行数变化，供迁移报告与「第二次跑增量必须为 0」的验收使用。</li>
 * </ol>
 */
public class MigrationContext {

    /**
     * 待落库的一条问题。
     */
    public record PendingIssue(String legacyTable, String legacyId, String targetTable, Long targetId,
                               String kind, String detail) {
    }

    @Getter
    private final String batchNo;

    /**
     * 旧记录 → 新主键，按 legacy_table 分组。值是 {@code null} 表示「解析过但失败」，
     * 避免同一条旧记录反复查库并重复记 issue。
     */
    private final Map<String, Map<String, Long>> resolved = new LinkedHashMap<>();

    private final List<PendingIssue> issues = new ArrayList<>();

    /**
     * 已处理（含被判定为 dropped）的旧记录条数。
     */
    @Getter
    private int processedCount;

    /**
     * 本次真正新插入的目标行数；断点重跑时应为 0。
     */
    @Getter
    private int insertedCount;

    /**
     * 命中已有行而复用的次数。
     */
    @Getter
    private int reusedCount;

    /**
     * 因为无法落库而被跳过的旧记录数（仍记 issue）。
     */
    @Getter
    private int droppedCount;

    /**
     * 已迁移的旧记录 id（同一旧记录在一次运行里只迁一次，防止样本重复导致重复插入）。
     */
    private final Set<String> handled = new LinkedHashSet<>();

    @Getter
    @Setter
    private boolean dryRun;

    public MigrationContext(String batchNo, boolean dryRun) {
        this.batchNo = batchNo;
        this.dryRun = dryRun;
    }

    /**
     * 记录一条已解析的映射。
     */
    public void putResolved(String legacyTable, String legacyId, Long targetId) {
        resolved.computeIfAbsent(legacyTable, key -> new LinkedHashMap<>()).put(legacyId, targetId);
    }

    /**
     * 查已解析的映射；{@code null} 表示没解析过，{@code Optional.empty()} 语义由
     * {@link #isResolvedAttempted} 区分。
     */
    public Long getResolved(String legacyTable, String legacyId) {
        Map<String, Long> table = resolved.get(legacyTable);
        return table == null ? null : table.get(legacyId);
    }

    /**
     * 这条旧引用是否已经尝试解析过（含失败）。
     */
    public boolean isResolvedAttempted(String legacyTable, String legacyId) {
        Map<String, Long> table = resolved.get(legacyTable);
        return table != null && table.containsKey(legacyId);
    }

    /**
     * 登记一条待确认问题。
     */
    public void addIssue(String legacyTable, String legacyId, String targetTable, Long targetId,
                         String kind, String detail) {
        issues.add(new PendingIssue(legacyTable, legacyId, targetTable, targetId, kind, detail));
    }

    public List<PendingIssue> getIssues() {
        return List.copyOf(issues);
    }

    /**
     * 每张旧表开始迁移时记下 issue 游标：上下文按批次共享后，
     * 落库时只写「本表这一轮新产生的」那一段，避免把前面表的问题重复写到自己名下。
     */
    private final Map<String, Integer> issueCursor = new LinkedHashMap<>();

    /**
     * 标记某张旧表开始迁移，返回本轮之前已累积的 issue 条数。
     */
    public int beginIssues(String legacyTable) {
        int start = issues.size();
        issueCursor.put(legacyTable, start);
        return start;
    }

    /**
     * 取某张旧表这一轮新产生的问题。
     */
    public List<PendingIssue> getIssuesSince(String legacyTable) {
        int start = issueCursor.getOrDefault(legacyTable, 0);
        if (start >= issues.size()) {
            return List.of();
        }
        return List.copyOf(issues.subList(start, issues.size()));
    }

    /**
     * 标记一条旧记录已处理；返回 false 说明本次运行里已经处理过（重复样本）。
     */
    public boolean markHandled(String legacyTable, String legacyId) {
        return handled.add(legacyTable + "#" + legacyId);
    }

    /**
     * 统计：一条旧记录被处理完毕。
     */
    public void countProcessed() {
        processedCount++;
    }

    public void countInserted() {
        insertedCount++;
    }

    public void countReused() {
        reusedCount++;
    }

    public void countDropped() {
        droppedCount++;
    }

    /**
     * 规则主动丢弃的旧记录条数（缺姓名 / 缺日期 / 人员匹配不上等），
     * 与「异常失败」区分开：丢弃是迁移器的正常输出，差异进清单靠签认关，
     * 失败才是要重跑的问题。
     */
    public int droppedCount() {
        return droppedCount;
    }

    /**
     * 处理掉的旧记录 = 新插入 + 复用 + 丢弃，用于行数守恒校验的第一半。
     */
    public int accountedCount() {
        return insertedCount + reusedCount + droppedCount;
    }

}