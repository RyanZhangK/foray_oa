package cn.foray.oa.server.dal.dataobject.attendance;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * Foray 值日登记 DO（表 {@code foray_attendance_duty}，旧 {@code foray_duty}）。
 *
 * <p>{@code dutyDate} 与 {@code weekday} <b>二选一</b>，由数据库 CHECK 约束
 * {@code chk_foray_attendance_duty_mode} 兜底——服务层校验会漏，导入脚本与手写 SQL 都能绕过它。
 * 查询时的优先级（按日期的行覆盖按星期的行，即旧口径「按日期的行优先」）
 * 落在 {@code ForayAttendanceDutyModeEnum#preferDateRows}。
 */
@TableName("foray_attendance_duty")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAttendanceDutyDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 按具体日期登记；与 {@link #weekday} 二选一。
     */
    private LocalDate dutyDate;

    /**
     * 按星期登记：1=周一 … 7=周日；与 {@link #dutyDate} 二选一。
     */
    private Integer weekday;

    /**
     * 同日多人排班的展示顺序。
     */
    private Integer sort;

    /**
     * 说明，例如「加练日调整」。
     */
    private String remark;

}