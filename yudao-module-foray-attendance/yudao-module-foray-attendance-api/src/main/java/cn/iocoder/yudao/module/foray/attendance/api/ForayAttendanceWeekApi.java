package cn.iocoder.yudao.module.foray.attendance.api;

import java.time.LocalDateTime;

/**
 * 考勤模块对外提供的「某人某周工时」只读契约。
 *
 * <p>为什么单独开这个接口：日程 / 采购这些兄弟模块只需要知道「这个人上周达没达标」，
 * 不该去读考勤的表和 DO。按 {@code docs/dev/demand/backend.md} 的约定，模块间只依赖对方的 -api，
 * 所以这里只暴露一个最小的只读方法，实现放在 -server 的 {@code ForayAttendanceWeekApiImpl}。
 *
 * <p>注意方法名刻意不用 {@code get}/{@code insert} 之类的前缀：本模块的
 * {@code ErrorCodeConstantsTest} 只允许本包内枚举/常量类用这些前缀，API 接口必须避开。
 */
public interface ForayAttendanceWeekApi {

    /**
     * 查询某人某周的最新结算结论。
     *
     * @param userId    用户编号
     * @param weekStart 考勤周周一（会被归一到该周周一）
     * @return 最新版本的结算结论；从未结算过返回 {@code null}（调用方必须容忍未知，而不是当成 0 小时）
     */
    ForayAttendanceWeekDTO fetchWeekSummary(Long userId, LocalDateTime weekStart);

}
