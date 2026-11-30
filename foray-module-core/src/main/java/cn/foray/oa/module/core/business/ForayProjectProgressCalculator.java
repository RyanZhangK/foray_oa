package cn.foray.oa.module.core.business;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 项目完成率计算（纯函数）。
 *
 * <p>口径严格对齐旧门户 {@code app/portal/compute.py}：
 * <ol>
 *   <li><b>有效事项</b>：事项的关联项目集合（主项目 {@code project_id} ∪ 多项目关联
 *       {@code foray_task_extra_project}）里包含本项目，且验收结果不是「取消」。
 *       旧门户 {@code valid_tasks_for_project()} 按 {@code project_ids} 集合判定——
 *       漏掉多项目关联会把「1/2 完成」算成「1/1」，这是审计点名过的错；</li>
 *   <li><b>完成</b>：验收结果 = 通过（{@code accept_result = 1}）。
 *       只看验收结果不看执行状态：提交了没批的不算完成，这是「未验收不计完成」的落点；</li>
 *   <li><b>百分比</b>：整数四舍五入（half-up），
 *       {@code pct = (done * 200 + total) // (2 * total)}。用整数运算是为了避免
 *       浮点 {@code 0.005} 类的舍入漂移，同时保证与旧门户逐字节一致；</li>
 *   <li><b>零分母</b>：项目下没有有效事项时返回 {@code done=0, total=0, percent=null}，
 *       由展示层写成「暂无事项」，而不是画一个 0% 的进度条（0% 会被误读成「全都延期」）。</li>
 * </ol>
 */
public final class ForayProjectProgressCalculator {

    private ForayProjectProgressCalculator() {
    }

    /**
     * 计算某个项目的完成率。
     *
     * @param projectId   目标项目编号
     * @param tasks       参与统计的事项（只需填好「关联项目集合」与「验收结果」两个字段）
     * @return 完成情况；永不为 null
     */
    public static Progress calculate(Long projectId, Collection<TaskRow> tasks) {
        if (projectId == null || tasks == null || tasks.isEmpty()) {
            return Progress.EMPTY;
        }
        int total = 0;
        int done = 0;
        for (TaskRow task : tasks) {
            if (task == null || !task.belongsTo(projectId)) {
                continue;
            }
            ForayAcceptResultEnum result = ForayAcceptResultEnum.of(task.acceptResult());
            if (result != null && result.isCancelled()) {
                // 验收取消的事项从分母里剔除：它既不算完成，也不该拉低完成率
                continue;
            }
            total++;
            if (result != null && result.isPassed()) {
                done++;
            }
        }
        if (total == 0) {
            return Progress.EMPTY;
        }
        int percent = (done * 200 + total) / (2 * total);
        return new Progress(done, total, percent);
    }

    /**
     * 由聚合结果直接构造 {@link Progress}：这是给「已拿到 done/total 两个数的调用方」的共享入口。
     *
     * <p>foray-server 的「项目进度」与「项目列表填充」两处都从
     * {@code selectAcceptStats} 拿到 done/total 后算同名百分比，之前各自复制了一遍
     * {@code (done*200+total)/(2*total)} 与零分母兜底；收敛到这里，避免口径漂移。
     * 零分母仍返回 {@link Progress#EMPTY}（展示层写「暂无事项」)。
     */
    public static Progress fromCounts(int done, int total) {
        if (total <= 0) {
            return Progress.EMPTY;
        }
        return new Progress(done, total, (done * 200 + total) / (2 * total));
    }

    /**
     * 从 MyBatis 聚合出的 {@link Map} 里安全取整数：无行 / 驱动把 COUNT 返回 null
     * 都按 0 处理（与旧的两个私有 {@code toInt} 完全一致，收敛成一份）。
     */
    public static int intOf(Map<String, Object> row, String key) {
        if (row == null) {
            return 0;
        }
        Object value = row.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return value == null ? 0 : Integer.parseInt(value.toString());
    }

    /**
     * 计算完成率所需的单行事项视图。
     *
     * <p>只暴露两个字段，而不是直接吃 DO：这样本类留在 {@code foray-module-core} 里
     * 不需要依赖 foray-server 的 dal 包，模块边界不被打破。
     */
    public interface TaskRow {

        /**
         * 与该事项关联的全部项目编号（含主项目）。
         */
        Collection<Long> projectIds();

        /**
         * 验收结果（{@code accept_result}），未提交验收时为 {@code null}。
         */
        Integer acceptResult();

        /**
         * 默认实现：判断本事项是否挂在目标项目下。
         *
         * <p>先判 {@code projectId == null} 再调用 {@code contains}：{@code Set.of(...)} 生成的
         * 不可变集合在 {@code contains(null)} 时会抛 NPE（{@code ImmutableCollections} 不允许 null 探测），
         * 而 {@code calculate(null, ...)} 属于合法的「查不到」场景，不该炸。
         */
        default boolean belongsTo(Long projectId) {
            if (projectId == null) {
                return false;
            }
            Collection<Long> ids = projectIds();
            return ids != null && ids.contains(projectId);
        }
    }

    /**
     * 完成情况。
     *
     * @param done    已完成数量（验收通过）
     * @param total   有效事项总数（排掉验收取消的）
     * @param percent 整数百分比，零分母时为 {@code null}
     */
    public record Progress(int done, int total, Integer percent) {

        /**
         * 零分母结果。
         */
        public static final Progress EMPTY = new Progress(0, 0, null);

        /**
         * 是否没有任何有效事项（展示层据此写「暂无事项」）。
         */
        public boolean isEmpty() {
            return total == 0;
        }

        /**
         * 展示用百分比文案：零分母给「暂无事项」，否则给「62%」这种整数串。
         */
        public String display() {
            return percent == null ? "暂无事项" : percent + "%";
        }

    }

    /**
     * 便捷工具：把一组编号打包成集合，用于构造 {@link TaskRow#projectIds()}。
     */
    public static Set<Long> toProjectIds(Long primaryProjectId, Collection<Long> extraProjectIds) {
        Set<Long> ids = new HashSet<>();
        if (primaryProjectId != null) {
            ids.add(primaryProjectId);
        }
        if (extraProjectIds != null) {
            extraProjectIds.stream().filter(id -> id != null).forEach(ids::add);
        }
        return ids;
    }

}