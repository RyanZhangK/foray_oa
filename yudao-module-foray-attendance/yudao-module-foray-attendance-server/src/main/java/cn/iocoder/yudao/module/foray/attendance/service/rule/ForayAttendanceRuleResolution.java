package cn.iocoder.yudao.module.foray.attendance.service.rule;

/**
 * 档位解析结果：用户这一次结算该用哪条规则、多少分钟、为什么命中。
 *
 * <p>契约由 {@code docs/dev/threshold-grades-spec.md} §5 定义，是「阈值分级」对外的唯一结论载体。
 * 四个字段各自回答一个问题，缺一个都得回头翻日志：
 * <ul>
 *   <li>{@link #minutes()}：阈值多少分钟（档位原值，<b>未</b>按请假折算）；</li>
 *   <li>{@link #ruleId()}：按哪条规则算的（规则表主键；兜底为 {@code 0}）；</li>
 *   <li>{@link #grade()}：命中的档位标识（规则表的 {@code grade} 列，兜底为 {@code fallback}）；</li>
 *   <li>{@link #matchedBy()}：<b>为什么</b>命中的，取值形如 {@code 'ALL'} / {@code 'USER:12'} / {@code 'DEPT:103'}
 *       / {@code 'GLOBAL'} / {@code 'FALLBACK'}。</li>
 * </ul>
 *
 * <p><b>与请假折算的关系</b>：这里给的是档位原值。本周实际适用阈值 = 档位原值按请假的工作日天数折算，
 * 折算发生在 {@code ForayAttendanceWeekServiceImpl}（它同时看得到规则与请假列表）。
 * 快照里 {@code base_required_minutes_per_week} 写这个原值，{@code required_minutes_per_week} 写折算后的值。
 *
 * @param minutes   阈值（分钟），档位原值；兜底时等于 {@code ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES}
 * @param ruleId    命中的规则编号；兜底时 {@code 0}（{@link ForayAttendanceRuleServiceImpl#FALLBACK_RULE_ID}），不会为 {@code null}
 * @param grade     命中的档位标识；规则未填 {@code grade} 时为 {@code 'default'}；兜底为 {@code 'fallback'}
 * @param matchedBy 命中原因，见类注释
 */
public record ForayAttendanceRuleResolution(int minutes, long ruleId, String grade, String matchedBy) {

    /** {@link #matchedBy()}：命中 {@code applies_to = 'ALL'} 的本租户规则。 */
    public static final String MATCHED_BY_ALL = "ALL";
    /** {@link #matchedBy()}：命中 {@code tenant_id = 0} 的全局默认档。 */
    public static final String MATCHED_BY_GLOBAL = "GLOBAL";
    /** {@link #matchedBy()}：规则表里没有任何可用规则，用常量兜底。 */
    public static final String MATCHED_BY_FALLBACK = "FALLBACK";
    /** {@link #grade()} 的兜底值。 */
    public static final String GRADE_FALLBACK = "fallback";

    /**
     * 构造 {@code 'USER:12'} / {@code 'DEPT:103'} 形态的命中描述。
     */
    public static String matchedBy(String targetType, Long targetId) {
        return targetType + ":" + targetId;
    }

}