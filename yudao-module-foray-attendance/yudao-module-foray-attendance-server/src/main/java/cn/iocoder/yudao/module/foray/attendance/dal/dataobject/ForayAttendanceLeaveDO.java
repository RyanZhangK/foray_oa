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
 * 请假记录 DO（{@code foray_attendance_leave}）。
 *
 * <p><b>一天一行</b>：跨天请假（例如周三到周五）在落库时展开成三行。这样结算只需
 * 「本周哪几天请假」这一种查询，不需要在纯函数里再做区间与周的交集运算，也不会出现
 * 「区间跨周时漏算周四」这类 off-by-one。
 *
 * <p>{@code (tenant_id, user_id, leave_date)} 唯一：同一天重复提交请假直接失败，
 * 而不是悄悄多一条把请假天数算成 2。
 */
@TableName("foray_attendance_leave")
@KeySequence("foray_attendance_leave_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceLeaveDO extends TenantBaseDO {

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
     * 请假日期
     */
    private LocalDate leaveDate;
    /**
     * 请假类型，见 {@code ForayAttendanceLeaveKindEnum}：1 事假 / 2 病假 / 3 公假 / 4 其它
     */
    private Integer leaveKind;
    /**
     * 请假原因
     */
    private String reason;

}
