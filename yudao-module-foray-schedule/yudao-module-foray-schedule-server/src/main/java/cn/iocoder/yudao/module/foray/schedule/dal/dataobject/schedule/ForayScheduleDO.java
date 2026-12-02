package cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 日程 DO（表 {@code foray_schedule}）。
 *
 * <p>三处关键设计：
 * <ol>
 *   <li><b>纯时间语义</b>：{@link #type} 区分时间点（POINT，开始 = 结束）与时间段（PERIOD，结束 &gt; 开始）；
 *       开始 / 结束两列在两种类型下都有值，查询与重叠判定只看这两列，不按 type 分表分列；</li>
 *   <li><b>没有 notify 字段</b>：提醒是独立表 {@code foray_schedule_reminder} 的外挂语义。
 *       日程主表一旦长出「是否提醒」之类的布尔列，改期就会漏改提醒，业务方也分不清谁说了算，
 *       所以提醒只认独立表（见 {@link ForayScheduleReminderDO}）；</li>
 *   <li><b>状态只有两个取值</b>：1 正常 / 2 已取消。待进行 / 进行中 / 已结束是<b>派生</b>展示态，不落库。</li>
 * </ol>
 *
 * <p>时间字段的精度：{@link #startTime} / {@link #endTime} 是「落到分钟」的实际时刻——
 * 纯日期精度时由服务层补成当日 00:00、{@link #endTime} 补成当日 23:59；无结束时刻的 POINT 则由
 * {@link #allDay} / {@link #precision} 与 start/end 相等表达。之所以不在库里再存一份「日期列」，
 * 是为了让重叠查询只有一组列可写（见 {@code ForayScheduleMapper#selectListByTimeRange}）。
 *
 * @author foray
 */
@TableName("foray_schedule")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayScheduleDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 类型：1 时间点 / 2 时间段，见 {@link cn.iocoder.yudao.module.foray.schedule.enums.ForayScheduleTypeEnum}
     */
    private Integer type;

    /**
     * 标题
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 项目编号（外部引用，本模块不校验其存在性）
     */
    private Long projectId;

    /**
     * 开始时间（一律非空；纯日期精度时为当日 00:00）
     */
    private LocalDateTime startTime;

    /**
     * 结束时间（一律非空；POINT 时与开始相同，纯日期精度时为当日 23:59）
     */
    private LocalDateTime endTime;

    /**
     * 是否全天：纯日期精度时为 true（前端按「天」渲染）
     */
    private Boolean allDay;

    /**
     * 时间精度：1 纯日期 / 2 精确时刻，见
     * {@link cn.iocoder.yudao.module.foray.schedule.service.time.ForayTimePrecisionEnum}
     *
     * <p>列名必须带反引号：{@code PRECISION} 是 MySQL 8.0 的保留字，裸写会让 MyBatis-Plus 生成的
     * INSERT/UPDATE/条件片段直接报 {@code 1064 syntax error}。H2 不把 precision 当保留字，
     * 所以单测全绿也发现不了——这里显式转义，避免依赖具体数据库实现。
     */
    @TableField("`precision`")
    private Integer precision;

    /**
     * 状态：1 正常 / 2 已取消，见
     * {@link cn.iocoder.yudao.module.foray.schedule.service.time.ForayScheduleStatusEnum}
     */
    private Integer status;

    /**
     * 优先级：P0 / P1 / P2 / P3，可空
     */
    private String priority;

    /**
     * 负责人用户编号（冗余自参与人表，便于排序与展示；真值以参与人表 OWNER 行为准）
     */
    private Long ownerUserId;

    private Integer sort;

}