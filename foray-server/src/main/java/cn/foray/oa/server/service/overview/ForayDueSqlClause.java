package cn.foray.oa.server.service.overview;

import cn.foray.oa.module.core.business.ForayDueRule;

import java.time.LocalDateTime;

/**
 * 逾期 / 临期的 SQL 子句，总览与工作台共用一份口径。
 *
 * <p>两个计数页（总览、工作台）都按「未完成且截止早于现在」数逾期、「未完成且截止落在
 * [now, now+72h)」数临期。几十个字符的差别看着小，两头各写一遍后早晚会漂——
 * 页面上的「逾期 2 个」和列表里能点开的条目就对不上。所以这里抽成唯一实现：
 * 逾期 / 临期的边界口径改这里一处，两个页同时生效。
 *
 * <p>口径以 {@link ForayDueRule} 为准：纯日期事项的截止边界是<b>次日 00:00</b>
 * （当天到期不算逾期，过了当天零点才算），临期阈值是 {@link ForayDueRule#DUE_SOON_HOURS} 小时。
 */
public final class ForayDueSqlClause {

    private ForayDueSqlClause() {
    }

    /**
     * 逾期条件：未完成（在调用方拼接）且截止严格早于 {@code now}。
     *
     * @param col 列前缀，如 {@code "t."}（工作台的别名）或 {@code ""}（总览无别名）
     */
    public static String overdue(String col, LocalDateTime now) {
        return " AND ((" + col + "due_time IS NOT NULL AND " + col + "due_time < '" + ts(now) + "')"
                + " OR (" + col + "due_time IS NULL AND " + col + "due_date IS NOT NULL"
                + " AND " + col + "due_date < '" + now.toLocalDate() + "'))";
    }

    /**
     * 临期条件：未完成且截止落在 {@code [from, to)}。
     *
     * @param col 列前缀，同上
     */
    public static String dueSoon(String col, LocalDateTime from, LocalDateTime to) {
        return " AND ((" + col + "due_time IS NOT NULL AND " + col + "due_time >= '" + ts(from)
                + "' AND " + col + "due_time < '" + ts(to) + "')"
                + " OR (" + col + "due_time IS NULL AND " + col + "due_date IS NOT NULL"
                + " AND " + col + "due_date >= '" + from.toLocalDate()
                + "' AND " + col + "due_date < '" + to.toLocalDate() + "'))";
    }

    private static String ts(LocalDateTime value) {
        return value.withNano(0).toString().replace('T', ' ');
    }

}