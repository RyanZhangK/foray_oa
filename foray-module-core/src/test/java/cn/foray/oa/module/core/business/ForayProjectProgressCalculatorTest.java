package cn.foray.oa.module.core.business;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目完成率口径测试。
 *
 * <p>逐条钉住旧门户 {@code compute.py::project_progress} 的行为：
 * 多项目关联进分母、验收取消出分母、只认验收通过、整数 half-up、零分母返回「暂无事项」。
 */
@DisplayName("ForayProjectProgressCalculator - 完成率口径")
class ForayProjectProgressCalculatorTest {

    /**
     * 测试用的最小事项视图实现。
     */
    private static ForayProjectProgressCalculator.TaskRow task(Collection<Long> projectIds, Integer acceptResult) {
        return new ForayProjectProgressCalculator.TaskRow() {
            @Override
            public Collection<Long> projectIds() {
                return projectIds;
            }

            @Override
            public Integer acceptResult() {
                return acceptResult;
            }
        };
    }

    private static ForayProjectProgressCalculator.TaskRow task(Long projectId, Integer acceptResult) {
        return task(Set.of(projectId), acceptResult);
    }

    @Test
    @DisplayName("零分母：项目下没有事项时 percent 为 null，展示「暂无事项」")
    void emptyProjectHasNoPercent() {
        ForayProjectProgressCalculator.Progress progress =
                ForayProjectProgressCalculator.calculate(1L, List.of());
        assertEquals(0, progress.done());
        assertEquals(0, progress.total());
        assertNull(progress.percent(), "零分母不能给 0%，否则会被误读成「全都延期」");
        assertTrue(progress.isEmpty());
        assertEquals("暂无事项", progress.display());

        // 项目存在但事项都挂在别的项目上，也是零分母
        ForayProjectProgressCalculator.Progress other = ForayProjectProgressCalculator.calculate(1L,
                List.of(task(2L, 1)));
        assertTrue(other.isEmpty());
        assertNull(other.percent());
    }

    @Test
    @DisplayName("只认验收通过：未提交验收、退回、取消都不计入完成")
    void onlyAcceptedCountsAsDone() {
        ForayProjectProgressCalculator.Progress progress = ForayProjectProgressCalculator.calculate(1L, List.of(
                task(1L, 1),   // 通过 → 完成
                task(1L, null), // 未提交验收 → 未完成
                task(1L, 2),   // 退回 → 未完成
                task(1L, 0)    // 非法值 → 未完成
        ));
        assertEquals(1, progress.done());
        assertEquals(4, progress.total());
        assertEquals(25, progress.percent());
    }

    @Test
    @DisplayName("验收取消的事项从分母里剔除，不拉低完成率")
    void cancelledIsExcludedFromDenominator() {
        ForayProjectProgressCalculator.Progress progress = ForayProjectProgressCalculator.calculate(1L, List.of(
                task(1L, 1),  // 完成
                task(1L, 3),  // 验收取消 → 整条剔除
                task(1L, null) // 未完成
        ));
        assertEquals(1, progress.done());
        assertEquals(2, progress.total(), "取消的事项既不进分子也不进分母");
        assertEquals(50, progress.percent());
    }

    @Test
    @DisplayName("多项目关联：事项挂在多个项目下时，每个项目都要把它算进分母")
    void extraProjectsJoinTheDenominator() {
        // 事项 A 同时关联项目 1 与项目 2，且已通过
        ForayProjectProgressCalculator.TaskRow shared = task(Set.of(1L, 2L), 1);
        ForayProjectProgressCalculator.TaskRow onlyOne = task(Set.of(1L), null);

        ForayProjectProgressCalculator.Progress p1 =
                ForayProjectProgressCalculator.calculate(1L, List.of(shared, onlyOne));
        assertEquals(2, p1.total());
        assertEquals(1, p1.done());
        assertEquals(50, p1.percent());

        ForayProjectProgressCalculator.Progress p2 =
                ForayProjectProgressCalculator.calculate(2L, List.of(shared, onlyOne));
        assertEquals(1, p2.total(), "项目 2 只关联了共享事项，只算 1 条");
        assertEquals(1, p2.done());
        assertEquals(100, p2.percent());
    }

    @Test
    @DisplayName("多项目关联漏算的回归：1/2 不能被算成 1/1")
    void regressionTwoTaskProject() {
        // 历史 bug：只按主项目 project_id 过滤，共享事项在第二个项目里算了两次或漏算
        ForayProjectProgressCalculator.TaskRow a = task(Set.of(10L, 20L), 1);
        ForayProjectProgressCalculator.TaskRow b = task(Set.of(20L), null);
        ForayProjectProgressCalculator.Progress p =
                ForayProjectProgressCalculator.calculate(20L, List.of(a, b));
        assertEquals(2, p.total());
        assertEquals(1, p.done());
        assertEquals(50, p.percent(), "1/2 必须是 50%，不能因为多项目关联被算成 1/1 的 100%");
    }

    @Test
    @DisplayName("整数 half-up：1/8 舍到 13%，3/8 舍到 38%，5/8 舍到 63%")
    void percentageUsesIntegerHalfUpRounding() {
        assertEquals(13, calcPercent(1, 8));
        assertEquals(25, calcPercent(1, 4));
        assertEquals(38, calcPercent(3, 8));
        assertEquals(63, calcPercent(5, 8));
        assertEquals(67, calcPercent(2, 3));
    }

    private static Integer calcPercent(int done, int total) {
        java.util.List<ForayProjectProgressCalculator.TaskRow> tasks = new java.util.ArrayList<>();
        for (int i = 0; i < total; i++) {
            tasks.add(task(1L, i < done ? 1 : null));
        }
        return ForayProjectProgressCalculator.calculate(1L, tasks).percent();
    }

    @Test
    @DisplayName("全部完成给 100%，全部未完成给 0%（有分母时 0% 是真实值）")
    void fullAndZeroProgress() {
        ForayProjectProgressCalculator.Progress allDone = ForayProjectProgressCalculator.calculate(1L, List.of(
                task(1L, 1), task(1L, 1)));
        assertEquals(100, allDone.percent());
        assertEquals("100%", allDone.display());

        ForayProjectProgressCalculator.Progress noneDone = ForayProjectProgressCalculator.calculate(1L, List.of(
                task(1L, null), task(1L, 2)));
        assertEquals(0, noneDone.percent());
        assertEquals("0%", noneDone.display());
        assertFalse(noneDone.isEmpty(), "有分母时 0% 是真实值，不能展示成「暂无事项」");
    }

    @Test
    @DisplayName("异常入参：null 项目、null 集合、null 行、无关联事项都安全")
    void nullAndMalformedInputsAreSafe() {
        assertTrue(ForayProjectProgressCalculator.calculate(null, List.of(task(1L, 1))).isEmpty());
        assertTrue(ForayProjectProgressCalculator.calculate(1L, null).isEmpty());
        ForayProjectProgressCalculator.Progress withNullRow =
                ForayProjectProgressCalculator.calculate(1L, java.util.Arrays.asList(null, task(1L, 1)));
        assertEquals(1, withNullRow.total());
        assertEquals(1, withNullRow.done());
        assertTrue(ForayProjectProgressCalculator.calculate(1L, List.of(task((Collection<Long>) null, 1))).isEmpty());
    }

    @Test
    @DisplayName("toProjectIds 合并主项目与多项目关联，去重且忽略 null")
    void toProjectIdsMergesAndDedupes() {
        Set<Long> ids = ForayProjectProgressCalculator.toProjectIds(10L,
                java.util.Arrays.asList(10L, null, 20L));
        assertEquals(Set.of(10L, 20L), ids);
        assertEquals(Set.of(10L), ForayProjectProgressCalculator.toProjectIds(10L, null));
        assertTrue(ForayProjectProgressCalculator.toProjectIds(null, null).isEmpty());
    }

    @Test
    @DisplayName("belongsTo 默认实现按集合包含判定，主项目与额外项目一视同仁")
    void belongsToUsesTheWholeSet() {
        ForayProjectProgressCalculator.TaskRow shared = task(Set.of(1L, 2L), 1);
        assertTrue(shared.belongsTo(1L));
        assertTrue(shared.belongsTo(2L));
        assertFalse(shared.belongsTo(3L));
        assertFalse(shared.belongsTo(null));
    }

}