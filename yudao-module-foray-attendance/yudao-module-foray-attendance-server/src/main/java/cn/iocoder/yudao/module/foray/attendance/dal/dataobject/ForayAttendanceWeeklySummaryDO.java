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
     * 命中依据：{@code 'ALL'} / {@code 'USER:12'} / {@code 'DEPT:103'} / {@code 'GLOBAL'} / {@code 'FALLBACK'}。
     *
     * <p><b>必须是结算当时写下来的结论，不能现查规则推断</b>：挂靠关系随时会被调整，今天把某人从
     * {@code DEPTS} 档挪到 {@code USERS} 档，上周的快照仍应回答「那周是因为挂在部门 103 下才用这档」。
     * 现查只能回答「这条规则<em>现在</em>适用于谁」，还会随改配置篡改历史
     * （规格 §2：结论不可追溯篡改）。
     *
     * <p><b>不进幂等指纹</b>（见 {@code ForayAttendanceWeeklySummaryMapper#selectByFingerprint}）：
     * 它只影响可解释性，进了指纹会让「改一次挂靠」给全公司凭空多出一版快照。
     * 指纹命中复用旧版本时，本列也沿用旧版本——结论没变，解释也没变。
     *
     * <p>加列之前的历史行该列为 {@code NULL}。
     */
    private String matchedBy;
    /**
     * 结算当时的档位键（{@code foray_attendance_rule.grade}，如 {@code default} / {@code rookie}）。
     *
     * <p>同样是快照而非外键关联：规则后来改名/改档，历史行仍如实显示当时的档位键。
     * 加列之前的历史行该列为 {@code NULL}——读侧如实返回 {@code null}（「当时是哪档」未记录），
     * <b>不回落成 {@code 'default'}</b>：把「不知道」显示成「默认档」比不显示更糟。
     */
    private String grade;
    /**
     * 达标判定口径：{@code 'gte'}（当前，大于等于）/ {@code 'gt'}（已废弃，严格大于）。
     *
     * <p>由 {@code sql/mysql/foray_attendance_rule_grades.sql} 3.3 段打标：加列之前就已存在的行一律
     * {@code 'gt'}，之后的结算一律 {@code 'gte'}。取值为 {@code NULL} 表示「未记录」，读侧不猜。
     */
    private String caliber;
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
