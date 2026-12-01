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
import java.time.LocalDateTime;

/**
 * 结算批次日志 DO（{@code foray_attendance_settlement_log}），一次 Job / 一次手动结算一行。
 *
 * <p>记录「某一天跑了一次结算，处理了多少人、新增了几个版本、复用了几个版本、哪些人失败」。
 * 单用户失败不会中断整批（{@code failed_user_ids} 里留编号），运维据此定点重跑，
 * 而不是把整周重算一遍——这也是纯函数 + 追加版本带来的好处：重跑只会得到同一个答案。
 */
@TableName("foray_attendance_settlement_log")
@KeySequence("foray_attendance_settlement_log_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForayAttendanceSettlementLogDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    /**
     * 结算的考勤周周一
     */
    private LocalDate weekStartDate;
    /**
     * 触发来源，见 {@code ForayAttendanceSettlementSourceEnum}：1 定时任务 / 2 手动
     */
    private Integer triggerSource;
    /**
     * 本批处理的用户数
     */
    private Integer userTotal;
    /**
     * 本批新增的版本数
     */
    private Integer createdVersions;
    /**
     * 本批复用的版本数（指纹未变，直接跳过）
     */
    private Integer reusedVersions;
    /**
     * 失败的用户编号（逗号分隔）
     */
    private String failedUserIds;
    /**
     * 批次开始时间
     */
    private LocalDateTime startTime;
    /**
     * 批次结束时间
     */
    private LocalDateTime endTime;

}
