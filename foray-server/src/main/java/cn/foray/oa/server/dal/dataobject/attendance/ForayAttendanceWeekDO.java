package cn.foray.oa.server.dal.dataobject.attendance;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Foray 考勤周汇总 DO（表 {@code foray_attendance_week}）。
 *
 * <p>字段与 {@code docs/stage0-field-mapping.md} 2.5.2 节逐项对应。三处刻意设计：
 * <ol>
 *   <li>{@code (userId, weekStart)} 唯一索引是结算幂等的兜底：Job 只写<b>绝对值</b>
 *       （重算结果覆写），不做 {@code total = total + delta}；重复触发写的是同一个答案，
 *       真并发插入时唯一键让第二条失败而不是产生两行账；</li>
 *   <li>{@code weekBase} 是周初快照，页面上的「本周时长」= {@code hours - weekBase}——
 *       沿用旧门户口径，避免换周瞬间把上周的工时算进本周；</li>
 *   <li>{@code ok} 的口径是严格大于 30 小时（恰好 30 不算），整周请假时直接记为达标。</li>
 * </ol>
 */
@TableName("foray_attendance_week")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayAttendanceWeekDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户编号，对应 {@code system_users.id}。
     */
    private Long userId;

    /**
     * 考勤周起点：北京时间周一（纯日期，不是时刻）。
     */
    private LocalDate weekStart;

    /**
     * 本周绝对值时长（四位小数，服务端重算写入）。
     *
     * <p>{@code updateStrategy = ALWAYS}：这一列的含义是「算出来的绝对时长」，
     * 0 值必须能覆盖旧的 1.5 小时。MyBatis-Plus 默认跳过 null 与空串，
     * 这里显式声明，让它参与每一次结算更新——金额/时长这类绝对值列
     * 一旦漏写覆盖，页面就会一直显示上一版算错的数（实测踩过同类问题，见 stage2 文档踩坑第 12 条）。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal hours;

    /**
     * 周初时长快照。
     */
    private BigDecimal weekBase;

    /**
     * 上周时长。
     */
    private BigDecimal lastWeekHours;

    /**
     * 本周是否达标。
     */
    private Boolean ok;

    /**
     * 上周是否达标。
     */
    private Boolean lastWeekOk;

    /**
     * 是否整周请假：不参与达标判定。
     */
    private Boolean onLeave;

    /**
     * 整周请假原因。
     */
    private String leaveReason;

    /**
     * 异常天数（缺签退等的日期数）。
     */
    private Integer anomalyCount;

}