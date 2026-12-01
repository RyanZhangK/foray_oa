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
 * <p>幂等判据在服务层：同一周、同一规则、同一 {@code punch_fingerprint} 已经存在时直接复用，
 * 不新增版本。所以定时任务重复触发、补录后重跑、人工点「立即结算」都是安全的。
 *
 * <p>{@code required_minutes_per_week} 是<b>结算当时的规则快照</b>，不是外键关联——事后改规则
 * 不能让历史结论跟着变。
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
     * 本次结算使用的周要求（分钟），规则快照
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
