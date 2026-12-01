package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayDueRule;
import cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_PARTICIPANT_ROLE_INVALID;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_PERIOD_END_AFTER_START;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_PERIOD_END_REQUIRED;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_POINT_MUST_BE_INSTANT;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_TIME_REQUIRED;

/**
 * 日程时间计算（纯函数，无 Spring 依赖，可 100% 单测）。
 *
 * <p>这里只回答一个问题：<b>给定用户填的日期 / 时刻 / 精度 / 类型，落到库里应该是哪两个 LocalDateTime？</b>
 * 抽出来的原因是这段逻辑有三处极易写歪、且三处都用同一份：
 * <ol>
 *   <li>创建与更新日程（写 start_time / end_time）；</li>
 *   <li>改时间（重建提醒的截止边界）；</li>
 *   <li>提醒触发时刻（{@link ForayDueRule#reminderTriggerTime} 的入参边界）。</li>
 * </ol>
 *
 * <p>核心口径（与旧 ForayDueRule 一致，必须逐字保持）：
 * <ul>
 *   <li><b>纯日期截止取次日 00:00</b>：一张「3 月 1 日」的日程，到 3 月 1 日结束前都还没到期，
 *       边界是 3 月 2 日 00:00。把边界写成当日 00:00 会让日程在创建的那一刻就被判逾期；</li>
 *   <li><b>切换精度清除残留时间值</b>：精度在纯日期与精确时刻之间切换时，另一侧的值必须清掉，
 *       否则会留一个「看不见但参与计算」的旧时刻。</li>
 * </ul>
 *
 * @author foray
 */
public final class ForayScheduleTimeCalculator {

    private ForayScheduleTimeCalculator() {
    }

    /**
     * 计算后的时间对：{@code start} / {@code end} 都非空，{@code end >= start}。
     *
     * @param start     开始时刻（纯日期时为当日 00:00）
     * @param end       结束时刻（纯日期时为当日 23:59；时间点时等于开始）
     * @param precision 生效精度
     * @param allDay    是否全天
     */
    public record ScheduleTime(LocalDateTime start, LocalDateTime end, ForayTimePrecisionEnum precision,
                               boolean allDay) {

        /**
         * 截止边界：纯日期为「次日 00:00」，精确时刻为结束时刻本身。
         *
         * <p>直接复用 {@link ForayDueRule#dueBoundary}，保证「到期判定 / 逾期判定 / 提醒倒推」
         * 与旧系统逐毫秒一致——这是移植时最容易各自实现一遍然后慢慢漂移的地方。
         */
        public Long dueBoundaryMillis() {
            return ForayDueRule.dueBoundary(end.toLocalDate(),
                    precision == ForayTimePrecisionEnum.EXACT_TIME ? end : null, precision);
        }

        public LocalDateTime dueBoundary() {
            Long millis = dueBoundaryMillis();
            return millis == null ? null : ForayScheduleTimeHelper.toLocalDateTime(millis);
        }

    }

    /**
     * 从「日期 + 时刻」四件套算出落库的时间对。
     *
     * @param type      类型：时间点 / 时间段
     * @param precision 精度（null 走默认：精确时刻）
     * @param startDate 开始日期，必填
     * @param startTime 开始时刻，精确时刻精度时参与计算
     * @param endDate   结束日期，时间段时参与计算
     * @param endTime   结束时刻
     * @param allDay    是否全天，null 表示按精度推断
     */
    public static ScheduleTime calculate(Integer type, Integer precision,
                                         LocalDate startDate, LocalDateTime startTime,
                                         LocalDate endDate, LocalDateTime endTime,
                                         Boolean allDay) {
        if (startDate == null && startTime == null) {
            throw exception(SCHEDULE_TIME_REQUIRED);
        }
        ForayTimePrecisionEnum actualPrecision = ForayTimePrecisionEnum.of(precision);
        ForayScheduleTypeEnum actualType = ForayScheduleTypeEnum.of(type);

        LocalDate effectiveStartDate = startDate != null ? startDate : startTime.toLocalDate();
        boolean dateOnly = actualPrecision == ForayTimePrecisionEnum.DATE_ONLY;

        LocalDateTime start = dateOnly
                ? effectiveStartDate.atStartOfDay()
                : atDate(startTime != null ? startTime : effectiveStartDate.atStartOfDay(), effectiveStartDate);

        if (actualType == ForayScheduleTypeEnum.POINT) {
            // 时间点：结束 = 开始。用户多传的结束值一律忽略，避免「点」长出长度
            LocalDate pointDay = dateOnly ? effectiveStartDate : start.toLocalDate();
            return new ScheduleTime(start, start, actualPrecision, inferAllDay(allDay, actualPrecision, pointDay));
        }

        LocalDate effectiveEndDate = endDate != null ? endDate : (endTime != null ? endTime.toLocalDate() : null);
        if (effectiveEndDate == null) {
            throw exception(SCHEDULE_PERIOD_END_REQUIRED);
        }
        // 结束日不能早于开始日（被「按跨天处理」兜住之前先拦住明显的倒挂）
        if (effectiveEndDate.isBefore(start.toLocalDate())) {
            throw exception(SCHEDULE_PERIOD_END_AFTER_START);
        }
        LocalDateTime end;
        if (dateOnly) {
            // 纯日期时间段：末尾落在结束日的 23:59，保证「同一天 00:00 → 23:59」是段不是点
            end = effectiveEndDate.atTime(23, 59);
        } else {
            LocalDateTime rawEnd = endTime != null ? endTime : effectiveEndDate.atStartOfDay();
            end = atDate(rawEnd, effectiveEndDate);
            if (!end.isAfter(start)) {
                // 结束时刻早于开始（如 23:00 → 01:00），按跨天处理
                LocalDateTime rolled = end.plusDays(1);
                if (rolled.isAfter(start)) {
                    end = rolled;
                } else {
                    throw exception(SCHEDULE_PERIOD_END_AFTER_START);
                }
            }
        }
        if (!end.isAfter(start)) {
            throw exception(SCHEDULE_PERIOD_END_AFTER_START);
        }
        LocalDate periodEndDay = dateOnly ? effectiveEndDate : end.toLocalDate();
        return new ScheduleTime(start, end, actualPrecision, inferAllDay(allDay, actualPrecision, periodEndDay));
    }

    /**
     * 时间点日程的结束必须与开始一致：不一致说明调用方把「时间段」当「时间点」写了。
     */
    public static void validatePointInstant(LocalDateTime start, LocalDateTime end) {
        if (start != null && end != null && !start.equals(end)) {
            throw exception(SCHEDULE_POINT_MUST_BE_INSTANT);
        }
    }

    /**
     * 校验参与人角色：只允许 参与人 / 关注者（负责人由 ownerUserId 表达）。
     */
    public static void validateAssignableRole(Integer role) {
        if (role == null || !ForayParticipantRoleEnum.NON_OWNER_ROLES.contains(role)) {
            throw exception(SCHEDULE_PARTICIPANT_ROLE_INVALID);
        }
    }

    private static boolean inferAllDay(Boolean allDay, ForayTimePrecisionEnum precision, LocalDate day) {
        if (allDay != null) {
            return allDay;
        }
        return precision == ForayTimePrecisionEnum.DATE_ONLY;
    }

    private static LocalDateTime atDate(LocalDateTime time, LocalDate date) {
        return time.toLocalDate().equals(date) ? time : date.atTime(time.toLocalTime());
    }

}