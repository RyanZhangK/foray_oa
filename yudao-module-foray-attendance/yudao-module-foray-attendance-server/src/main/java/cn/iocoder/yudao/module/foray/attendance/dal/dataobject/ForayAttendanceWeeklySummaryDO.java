package cn.iocoder.yudao.module.foray.attendance.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 周结算快照 DO（{@code foray_attendance_weekly_summary}）。
 *
 * <p><b>只追加、不覆盖</b>：{@code (tenant_id, user_id, week_start_date, calculation_version)} 唯一，
 * 每次结算插入一个新版本，旧版本整行保留。想重算只能追加版本，不能 UPDATE 也不能 DELETE——
 * 「上周为什么算成 28 小时」这个问题，任何一天都能原样回答。
 *
 * <p>幂等判据在服务层：同一周、<b>最新版本</b>的规则编号 / 档位原值 / 折算阈值 / {@code punch_fingerprint}
 * 全部与本次一致时直接复用，不新增版本。所以定时任务重复触发、补录后重跑、人工点「立即结算」都是安全的。
 * 注意判据只跟「最新版本」比，不跟「历史上出现过的任意版本」比——否则撤销一次更正后会复活旧结论
 * （{@code docs/dev/audit-flow.md} P0-1）。
 *
 * <p>{@code base_required_minutes_per_week} 与 {@code required_minutes_per_week} 是<b>结算当时的规则快照</b>，
 * 不是外键关联——事后改规则不能让历史结论跟着变。两列语义不同（档位原值 / 折算后实际阈值），
 * 详见各自字段注释。
 */
@TableName("foray_attendance_weekly_summary")
@KeySequence("foray_attendance_weekly_summary_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceWeeklySummaryDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 用户编号
     */
    private Long userId;
    /**
     * 考勤周周一
     */
    private LocalDate weekStartDate;
    /**
     * 考勤周周日
     */
    private LocalDate weekEndDate;
    /**
     * 结算版本号，从 1 开始递增
     */
    private Integer calculationVersion;
    /**
     * 本次结算使用的规则编号；规则行缺失时为 {@code null}
     */
    private Long ruleId;
    /**
     * 档位给出的<b>原始</b>阈值（分钟，未按请假折算）——即 {@code foray_attendance_rule.required_minutes_per_week} 的原值。
     *
     * <p><b>与 {@link #requiredMinutesPerWeek} 语义不同，不可互换：</b>
     * <ul>
     *   <li>{@code baseRequiredMinutesPerWeek} = <b>档位原值</b>：这一周按哪一档判定就记哪一档的数字，
     *       不受请假影响。它回答「这个人的档位是多少分钟」；</li>
     *   <li>{@code requiredMinutesPerWeek} = <b>本周实际适用阈值</b>：已按本周请假的工作日天数折算，
     *       它回答「这一周他到底要干满多少分钟」。整周请假时为 0。</li>
     * </ul>
     * 例：档位 1800 分钟，本周请了 1 个工作日 → {@code base = 1800}、{@code required = 1440}。
     *
     * <p>为什么两列都要留：只看折算值，事后无法分辨「本来 1440 的档位」与「1800 的档位请了 1 天假」；
     * 只看原值，又算不出当时到底按多少分钟判定。契约上 <b>阈值展示一律取 {@code requiredMinutesPerWeek}</b>。
     *
     * <p>加列之前的旧数据该列为 {@code NULL}，读侧必须回落到 {@link #requiredMinutesPerWeek}（见
     * {@code ForayAttendanceWeekServiceImpl#baseMinutesOf}）。
     */
    private Integer baseRequiredMinutesPerWeek;
    /**
     * 本周<b>实际适用</b>的周要求（分钟）——已按本周请假的工作日天数折算（{@code base × (5 − leaveWorkdays) / 5}），
     * 是全系统唯一的达标判定阈值。
     *
     * <p><b>与 {@link #baseRequiredMinutesPerWeek} 语义不同，不可互换：</b>这里是折算后的数字；
     * 档位原值见 {@code baseRequiredMinutesPerWeek}。事后改规则不会改这两列中的任何一列——它们是历史快照。
     */
    private Integer requiredMinutesPerWeek;
    /**
     * 本周有效分钟数（绝对值）
     */
    private Integer workedMinutes;
    /**
     * 本周有效小时数（绝对值，四位小数）
     */
    private BigDecimal workedHours;
    /**
     * 异常计入的分钟数（缺签退等异常会话按 0 计，这里保留字段便于报表对齐旧口径）
     */
    private Integer anomalyMinutes;
    /**
     * 异常天数
     */
    private Integer anomalyDays;
    /**
     * 请假天数
     */
    private Integer leaveDays;
    /**
     * 是否整周请假
     */
    private Boolean onLeave;
    /**
     * 是否达标（整周请假记为达标）
     */
    private Boolean metRequired;
    /**
     * 打卡集合指纹（sha256 hex），幂等判据
     */
    private String punchFingerprint;
    /**
     * 结算来源，见 {@code ForayAttendanceSettlementSourceEnum}：1 定时任务 / 2 手动
     */
    private Integer settlementSource;

}
