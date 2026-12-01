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

import java.time.LocalDate;

/**
 * 值日登记 DO（{@code foray_attendance_duty}）。
 *
 * <p>两种登记方式共用一张表（{@code 阶段 0 字段对照} §2.7）：
 * <ul>
 *   <li>{@code duty_date} 非空、{@code weekday} 为空：<b>按日期</b>的临时安排；</li>
 *   <li>{@code duty_date} 为空、{@code weekday} 非空：<b>按星期</b>的长期规则（1=周一 … 7=周日）。</li>
 * </ul>
 * 查询某天的值日人员时：当天有日期行就用日期行，<b>没有才回落</b>到同星期的长期规则
 * （{@code ForayAttendanceDutyModeEnum.preferDateRows}）。这个优先级是旧门户的行为，不能改。
 *
 * <p>判重（L4）：MySQL 唯一索引对 NULL 不生效，而日期行的 {@code weekday} 与星期行的 {@code duty_date}
 * 恰好是 NULL，所以直接给两列建联合唯一键等于没建。这里落一列归一化的 {@link #dutyKey}
 * （{@code D-yyyy-MM-dd} 或 {@code W-1..7}），数据库层用 {@code uk_duty_tenant_key_user}
 * 兜住并发重复登记；服务层仍先查重，让批量提交里的重复变成「跳过」而不是「整批失败」。
 */
@TableName("foray_attendance_duty")
@KeySequence("foray_attendance_duty_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceDutyDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 值日日期；按星期登记时为 {@code null}
     */
    private LocalDate dutyDate;
    /**
     * 星期（1=周一 … 7=周日）；按日期登记时为 {@code null}
     */
    private Integer weekday;
    /**
     * 值日人员
     */
    private Long userId;
    /**
     * 去重键：日期行 {@code D-yyyy-MM-dd}，星期行 {@code W-1..7}。
     *
     * <p>由 {@link #buildDutyKey} 生成，不允许调用方直接赋值。
     */
    private String dutyKey;
    /**
     * 排序值，越小越靠前
     */
    private Integer sort;
    /**
     * 备注
     */
    private String remark;

    /**
     * 生成去重键。
     *
     * @param dutyDate 值日日期（按星期登记时为 null）
     * @param weekday  星期（按日期登记时为 null）
     * @return {@code D-yyyy-MM-dd} 或 {@code W-n}
     */
    public static String buildDutyKey(LocalDate dutyDate, Integer weekday) {
        if (dutyDate != null) {
            return "D-" + dutyDate;
        }
        return weekday == null ? null : "W-" + weekday;
    }

}
