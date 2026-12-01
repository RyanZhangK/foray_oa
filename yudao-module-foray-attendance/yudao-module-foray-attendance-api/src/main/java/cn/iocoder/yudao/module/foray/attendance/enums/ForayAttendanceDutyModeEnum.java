package cn.iocoder.yudao.module.foray.attendance.enums;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/**
 * 值日表的两种登记方式（{@code 阶段 0 字段对照} §2.7）。
 *
 * <p>旧表每行是「日期」或「星期」二选一，新库保留这个形态而不是强行归一成「日期」：
 * 按星期登记的是<b>长期规则</b>（例如「每周二器材组值日」），按日期登记的是<b>临时安排</b>
 * （例如「这周六加练，运营组值日」）。查询时两者合并，且<b>按日期的行优先</b>——
 * 这就是旧门户的行为，不能因为换库改掉。
 *
 * <p>本枚举是纯函数（零 Spring / MyBatis 依赖），供值日查询、旧数据解析与新表落库共用。
 * 新表 {@code foray_attendance_duty} 每条记录落成具体日期
 * （{@code duty_date = null} 表示按星期 pattern，落在 {@code weekday} 列）：
 * 查询某一天时，先看当天有没有「按日期」行，有就用它；没有才回落到同星期的长期规则行。
 */
public enum ForayAttendanceDutyModeEnum {

    /** 按具体日期登记：一次性安排，优先级高。 */
    DATE(1, "按日期"),

    /** 按星期登记：每周固定规则（1=周一 … 7=周日）。 */
    WEEKDAY(2, "按星期");

    private final Integer mode;
    private final String label;

    ForayAttendanceDutyModeEnum(Integer mode, String label) {
        this.mode = mode;
        this.label = label;
    }

    public Integer getMode() {
        return mode;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 按 {@code mode} 反查枚举，未知返回 {@code null}。
     */
    public static ForayAttendanceDutyModeEnum valueOfMode(Integer mode) {
        for (ForayAttendanceDutyModeEnum item : values()) {
            if (item.mode.equals(mode)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 判断一条登记属于哪种方式。
     *
     * @param dutyDate 日期，不填为 null
     * @param weekday  星期（1~7），不填为 null
     * @return 对应方式；两个都填或都不填返回 {@code null}，由调用方报错
     */
    public static ForayAttendanceDutyModeEnum of(LocalDate dutyDate, Integer weekday) {
        if (dutyDate != null && weekday == null) {
            return DATE;
        }
        if (dutyDate == null && weekday != null) {
            return WEEKDAY;
        }
        return null;
    }

    /**
     * 这条登记是否覆盖某一天：按日期的看同一天，按星期的看星期几。
     *
     * <p>这是「两种登记都能查到」的实现核心，查询侧只调它，不再自己写 if。
     */
    public boolean covers(LocalDate dutyDate, Integer weekday, LocalDate day) {
        if (day == null) {
            return false;
        }
        ForayAttendanceDutyModeEnum mode = of(dutyDate, weekday);
        if (mode == DATE) {
            return dutyDate.equals(day);
        }
        if (mode == WEEKDAY) {
            return weekday.equals(day.getDayOfWeek().getValue());
        }
        return false;
    }

    /**
     * 旧数据里的星期写法兼容。
     *
     * <p>认「周一 / 一 / 星期一 / mon / monday / 1」…「周日 / 周天 / 星期日 / 星期天 / 日 / 天 / 七 / 周七 / sun / sunday / 7」。
     * 这是旧门户可能出现的全部写法取并集：一旦这里缺一种，迁移或值日录入就会被判成「无法识别」。
     * 迁移侧不要再自建一份别名表，改这里一处即可。
     *
     * @return 1~7；无法识别返回 {@code null}
     */
    public static Integer parseWeekday(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim().toLowerCase();
        if (value.isEmpty()) {
            return null;
        }
        switch (value) {
            case "周一": case "一": case "星期一": case "mon": case "monday": case "1":
                return DayOfWeek.MONDAY.getValue();
            case "周二": case "二": case "星期二": case "tue": case "tuesday": case "2":
                return DayOfWeek.TUESDAY.getValue();
            case "周三": case "三": case "星期三": case "wed": case "wednesday": case "3":
                return DayOfWeek.WEDNESDAY.getValue();
            case "周四": case "四": case "星期四": case "thu": case "thursday": case "4":
                return DayOfWeek.THURSDAY.getValue();
            case "周五": case "五": case "星期五": case "fri": case "friday": case "5":
                return DayOfWeek.FRIDAY.getValue();
            case "周六": case "六": case "星期六": case "sat": case "saturday": case "6":
                return DayOfWeek.SATURDAY.getValue();
            case "周日": case "周天": case "星期日": case "星期天": case "日": case "天":
            case "七": case "周七": case "sun": case "sunday": case "7":
                return DayOfWeek.SUNDAY.getValue();
            default:
                return null;
        }
    }

    /**
     * 按「日期行优先、其次按星期行」合并当天的值日登记。
     *
     * @param dateDutyPersons    按日期登记的（该日）值日人员
     * @param weekdayDutyPersons 按星期登记的（该星期）值日人员
     * @return 查询结果：有日期行就用日期行，否则退到星期行
     */
    public static List<Long> preferDateRows(List<Long> dateDutyPersons, List<Long> weekdayDutyPersons) {
        if (dateDutyPersons != null && !dateDutyPersons.isEmpty()) {
            return List.copyOf(dateDutyPersons);
        }
        return weekdayDutyPersons == null ? List.of() : List.copyOf(weekdayDutyPersons);
    }
}