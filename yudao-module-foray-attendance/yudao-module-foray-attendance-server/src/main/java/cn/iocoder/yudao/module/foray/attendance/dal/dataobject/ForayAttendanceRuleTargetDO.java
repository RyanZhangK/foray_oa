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
 * 考勤规则适用对象 DO（{@code foray_attendance_rule_target}）。
 *
 * <p>「谁适用哪条档位」的关联行。一条 {@code applies_to = 'USERS'} 的规则可以有 N 行 {@code USER} 目标，
 * {@code 'DEPTS'} 的可以有 N 行 {@code DEPT} 目标；{@code 'ALL'} 的规则不写目标行。
 *
 * <p>为什么不用逗号拼接的 {@code applies_to_ids} 字段：拼接列的成员查询只能全表捞出来在内存里筛，
 * 也没法加唯一索引防重复。一行一个目标，命中的时候是一条走索引的等值查询。
 *
 * <p>{@code (tenant_id, rule_id, target_type, target_id)} 唯一：同一条规则不会重复挂同一个人 / 同一个部门。
 *
 * <p>继承 {@link TenantBaseDO}：多租户约束由框架自动拼 {@code tenant_id}，DO 里不再重复声明。
 */
@TableName("foray_attendance_rule_target")
@KeySequence("foray_attendance_rule_target_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceRuleTargetDO extends TenantBaseDO {

    /** {@link #targetType}：目标是用户。 */
    public static final String TARGET_TYPE_USER = "USER";
    /** {@link #targetType}：目标是部门（含其全部子部门）。 */
    public static final String TARGET_TYPE_DEPT = "DEPT";

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 所属规则编号（{@code foray_attendance_rule.id}）
     */
    private Long ruleId;
    /**
     * 目标类型，见 {@code ForayAttendanceRuleApplyTargetTypeEnum}：{@code USER} / {@code DEPT}
     */
    private String targetType;
    /**
     * 目标编号：{@code USER} 时为用户编号，{@code DEPT} 时为部门编号
     */
    private Long targetId;

}