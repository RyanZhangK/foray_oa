package cn.iocoder.yudao.module.foray.attendance.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.dromara.core.trans.vo.TransPojo;

import java.io.Serializable;
import java.time.LocalDateTime;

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
 * <h2>为什么这里<b>不</b>继承 {@code BaseDO} / {@code TenantBaseDO}：本表物理删除</h2>
 *
 * <p>{@code BaseDO.deleted} 带 {@code @TableLogic}，MyBatis-Plus 对带它的实体一律「逻辑删除」：
 * {@code deleteById} 变成 {@code UPDATE ... SET deleted = 1}，{@code selectList} 自动追加 {@code deleted = 0}。
 * 本表不能用它——建表初版把 {@code deleted} 放进了唯一键
 * {@code (tenant_id, rule_id, target_type, target_id, deleted)}，而 {@code deleted} 只有 0/1 两个值，
 * 同一个目标「加 → 删 → 加 → 删」到第二次删除时，新行也要变成 {@code deleted = 1}，
 * 与上一次删除留下的 {@code deleted = 1} 旧行撞键：
 *
 * <pre>
 * Duplicate entry '1-3-USER-100-\x01' for key 'foray_attendance_rule_target.uk_rule_target'
 * ### SQL: UPDATE foray_attendance_rule_target SET update_time = ?, updater = ?, deleted = 1 WHERE id = ? AND deleted = 0
 * </pre>
 *
 * <p>去掉唯一键里的 {@code deleted} 也不成立：软删的行还在表里，照样占着目标位，删了之后就加不回来。
 * 本表是纯关联关系（谁适用哪条档位），没有审计价值，所以正确做法是<b>物理删除</b>：
 *
 * <ul>
 *   <li>不继承 {@code BaseDO} → MP 在构建 {@code TableInfo} 时看不到任何 {@code @TableLogic} 字段，
 *       本表的一切 {@code delete*} 都是 {@code DELETE FROM}，一切查询都不带 {@code deleted = 0}。
 *       这是框架<b>自带的</b>机制（{@code TableInfoHelper} 按实体类的 {@code @TableField/@TableLogic}
 *       解析列），不需要自定义 {@code SqlInjector}、全局改配置或手写 DELETE 语句；</li>
 *   <li>不继承 {@code TenantBaseDO} 的代价要显式补回来：{@code TenantBaseDO} 同时承担两件事——
 *       提供 {@code tenant_id} 列，以及让 {@code TenantDatabaseInterceptor} 把这张表当作「参与租户拦截」
 *       （判据就是 {@code TenantBaseDO.class.isAssignableFrom(entityType)}）。所以这里：
 *       自行声明 {@code tenantId} 字段；并在类上加框架自带的 {@link TenantIgnore} 注解，
 *       把「本表不参与租户拦截」显式写出来，而不是依赖「读不到 TableInfo 就当外部表」这种副作用
 *       （本项目单组织、{@code yudao.tenant.enable=false}，拦截器本来也不生效）。</li>
 * </ul>
 *
 * <p><b>审计字段要自己填</b>：{@code creator / createTime / updater / updateTime} 保留了与 {@code BaseDO}
 * 相同的 {@code FieldFill} 声明，但框架的 {@code DefaultDBFieldHandler.insertFill} 第一行就是
 * {@code metaObject.getOriginalObject() instanceof BaseDO}——不继承 {code BaseDO} 就<b>不会被自动填充</b>，
 * {@code updateTime} 的 update 填充倒是按字段名生效。所以插入时必须在
 * {@code ForayAttendanceRuleServiceImpl#replaceTargets} 里显式给 {@code createTime/updateTime}
 * （NOT NULL，缺了直接 {@code Column 'create_time' cannot be null}），
 * {@code creator/updater} 允许 NULL、有登录人时一并填上。
 *
 * <p>表里的 {@code deleted} 列仍然保留（{@code NOT NULL DEFAULT b'0'}），只是不再被应用读写——
 * 留着是为了滚动发布期间旧 jar 还能正常落库、以及回滚脚本能复用表结构。
 */
@TableName("foray_attendance_rule_target")
@TenantIgnore
@KeySequence("foray_attendance_rule_target_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@ToString
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@JsonIgnoreProperties(value = "transMap") // Easy-Trans 会往 DO 里塞 transMap，避免 Jackson 缓存反序列化报错
public class ForayAttendanceRuleTargetDO implements Serializable, TransPojo {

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
    /**
     * 租户编号（单组织固定 1）；不继承 {@code TenantBaseDO}，因此在这里自行声明
     */
    private Long tenantId;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    /**
     * 最后更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    /**
     * 创建者
     */
    @TableField(fill = FieldFill.INSERT)
    private String creator;
    /**
     * 更新者
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updater;

}