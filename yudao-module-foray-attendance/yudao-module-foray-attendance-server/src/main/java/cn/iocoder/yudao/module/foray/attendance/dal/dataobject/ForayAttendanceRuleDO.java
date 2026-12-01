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
 * 服务层每次结算前读这里，取值优先级：
 * <ol>
 *   <li>本租户启用中的规则（{@code status = 0}，按 {@code id} 升序取第一条）；</li>
 *   <li>没有就退到 {@code tenant_id = 0} 的全局默认规则；</li>
 *   <li>还没有就兜底 {@code 1800} 分钟并打 warn——这是唯一允许的写死，且日志里必须看得见。</li>
 * </ol>
 * 结算时把当时用到的 {@code rule_id} 与 {@code required_minutes_per_week} 一并快照进周结算，
 * 事后改规则不会篡改历史结论。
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
