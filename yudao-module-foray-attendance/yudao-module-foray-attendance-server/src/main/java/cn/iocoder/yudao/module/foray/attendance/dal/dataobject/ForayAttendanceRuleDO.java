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

/**
 * 考勤规则 DO（{@code foray_attendance_rule}）。
 *
 * <p>周要求的<b>唯一</b>可配置来源。纯函数 {@code ForayAttendanceCalculator} 不硬编码阈值，
 * 服务层每次结算前读这里，取值优先级（详见 {@code docs/dev/threshold-grades-spec.md} §5）：
 * <ol>
 *   <li>本租户启用中、且适用该用户 / 其部门链的规则，按 {@code priority} 大者 → 分钟内大者取一条；</li>
 *   <li>没有就退到 {@code tenant_id = 0} 的全局 {@code applies_to = 'ALL'} 档（同样 priority 大者 → 分钟内大者）；</li>
 *   <li>还没有就兜底 {@code 1800} 分钟并打 warn——这是唯一允许的写死，且日志里必须看得见。</li>
 * </ol>
 * 结算时把当时用到的 {@code rule_id}、{@code required_minutes_per_week}（档位原值）与
 * 折算后的实际阈值一并快照进周结算，事后改规则不会篡改历史结论。
 *
 * <p><b>档位三列</b>（阈值分级）：
 * <ul>
 *   <li>{@code applies_to}：适用对象，{@code ALL} 全员 / {@code USERS} 指定人员 / {@code DEPTS} 指定部门子树；</li>
 *   <li>{@code priority}：档位优先级，数越大越优先；同优先级时取分钟数更大者（宽松优先）；</li>
 *   <li>{@code grade}：档位标识（仅供展示与追溯，不参与取值），{@code default} 为未分类。</li>
 * </ul>
 *
 * <p>继承 {@link TenantBaseDO}：多租户约束由框架自动拼 {@code tenant_id}，DO 里不再重复声明。
 */
@TableName("foray_attendance_rule")
@KeySequence("foray_attendance_rule_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceRuleDO extends TenantBaseDO {

    /** {@link #appliesTo}：适用于全员。 */
    public static final String APPLIES_TO_ALL = "ALL";
    /** {@link #appliesTo}：适用于 {@code foray_attendance_rule_target} 里 {@code target_type = 'USER'} 的人员。 */
    public static final String APPLIES_TO_USERS = "USERS";
    /** {@link #appliesTo}：适用于 {@code foray_attendance_rule_target} 里 {@code target_type = 'DEPT'} 的部门子树。 */
    public static final String APPLIES_TO_DEPTS = "DEPTS";

    /** {@link #grade} 的缺省值（未分类档位）。 */
    public static final String GRADE_DEFAULT = "default";

    /** 规则状态：启用（与 {@code CommonStatusEnum.ENABLE} 一致）。 */
    public static final Integer STATUS_ENABLE = 0;

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 规则名
     */
    private String name;
    /**
     * 档位标识（如 {@code default} / {@code senior} / {@code intern}）。
     *
     * <p>只用于展示与追溯，<b>不参与</b>取值：谁适用哪条规则由 {@code applies_to} + 目标表 + {@code priority} 决定，
     * 不是由档位名决定的。为空时按 {@link #GRADE_DEFAULT} 处理（兼容加列之前的旧行）。
     */
    private String grade;
    /**
     * 适用对象：{@link #APPLIES_TO_ALL} / {@link #APPLIES_TO_USERS} / {@link #APPLIES_TO_DEPTS}
     * （与 {@code yudao-module-foray-attendance-api} 里的 {@code ForayAttendanceRuleAppliesToEnum} 取值一致）。
     *
     * <p>为空时按 {@link #APPLIES_TO_ALL} 处理——加列之前的旧行全部是「全员一条规则」的语义。
     */
    private String appliesTo;
    /**
     * 档位优先级，数越大越优先；同优先级时取 {@link #requiredMinutesPerWeek} 更大者（宽松优先）
     */
    private Integer priority;
    /**
     * 每周最低有效工时（分钟），默认 1800 = 30 小时
     */
    private Integer requiredMinutesPerWeek;
    /**
     * 状态，见 {@code CommonStatusEnum}：0 开启 / 1 关闭
     */
    private Integer status;
    /**
     * 备注
     */
    private String remark;

}
