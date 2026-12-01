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
import java.time.LocalDateTime;

/**
 * 周结算的逐日明细 DO（{@code foray_attendance_day_row}）。
 *
 * <p>为什么单开一张表而不是在 summary 上塞 JSON：页面要按「哪天异常」列出来，
 * 也可能会按日期范围统计异常，放表里才能建索引；同时 {@code (summary_id, work_date)} 唯一
 * 保证同一版本不会出现两行同一天的数据（重复插入直接失败，而不是悄悄多一行）。
 *
 * <p>明细跟着版本走：新版本 = 新 summary_id = 新的一组 7 行，旧版本明细不动。
 */
@TableName("foray_attendance_day_row")
@KeySequence("foray_attendance_day_row_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceDayRowDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 所属周结算版本编号
     */
    private Long summaryId;
    /**
     * 用户编号（冗余，便于按人查明细）
     */
    private Long userId;
    /**
     * 业务日期
     */
    private LocalDate workDate;
    /**
     * 该日有效小时数（四位小数）
     */
    private BigDecimal workedHours;
    /**
     * 该日有效秒数（整数，便于对账，避免小数误差）
     */
    private Integer workedSeconds;
    /**
     * 该日异常会话数（缺签退）
     */
    private Integer anomalySessions;
    /**
     * 该日最早的签到时刻
     */
    private LocalDateTime firstCheckInAt;
    /**
     * 该日最晚的签退时刻
     */
    private LocalDateTime lastCheckOutAt;

}
