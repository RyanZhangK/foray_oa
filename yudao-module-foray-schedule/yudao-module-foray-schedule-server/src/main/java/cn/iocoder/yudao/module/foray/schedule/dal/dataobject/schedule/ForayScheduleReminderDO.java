package cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 日程提醒 DO（表 {@code foray_schedule_reminder}）——提醒的<b>唯一</b>真值。
 *
 * <p>为什么提醒必须独立成表，而不是在 {@code foray_schedule} 上加 notify 列：
 * <ol>
 *   <li><b>一条日程可以有多个提醒</b>（提前 1 天 + 提前 1 小时），一列布尔装不下；</li>
 *   <li><b>发送要可重入、可重试、可审计</b>：一次发送失败要记录错误、安排下次重试，布尔列无从表达；</li>
 *   <li><b>改期 / 取消要能作废旧提醒</b>：日程时间一变，提醒从「待发送」原子地转成「已取消」再重建，
 *       主表上的 notify 列做不到这种状态迁移。</li>
 * </ol>
 *
 * <p>幂等的落点：
 * <ul>
 *   <li>{@code uk_schedule_advance}：同一日程同一提前量只允许一条有效提醒，重复建提醒不会重复发；</li>
 *   <li>{@link #status} 的抢占式迁移 {@code 0 → 1}（见 {@code ForayScheduleReminderMapper#claim}）：
 *       多个 Job 实例同时跑到点时，只有一个能抢到，其余拿到 0 行影响直接跳过。</li>
 * </ul>
 *
 * @author foray
 */
@TableName("foray_schedule_reminder")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayScheduleReminderDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 日程编号
     */
    private Long scheduleId;

    /**
     * 提醒提前分钟数，相对截止边界倒推（0 = 准点）
     */
    private Integer advanceMinutes;

    /**
     * 触发时刻。改期或改精度时由服务层整批重建，Job 只认这一列
     */
    private LocalDateTime triggerTime;

    /**
     * 状态：0 待发送 / 1 发送中 / 2 已发送 / 3 发送失败 / 4 已取消，见
     * {@link cn.iocoder.yudao.module.foray.schedule.enums.ForayReminderStatusEnum}
     */
    private Integer status;

    /**
     * 已重试次数
     */
    private Integer retryCount;

    /**
     * 下次重试时刻（仅 FAILED 有效）
     */
    private LocalDateTime nextRetryTime;

    /**
     * 最近一次失败原因（截断保存，避免超长堆栈撑爆行）
     */
    private String lastError;

    /**
     * 发送成功时刻
     */
    private LocalDateTime sentTime;

    /**
     * 逻辑删除感知的唯一键辅助列：{@code scheduleId_advanceMinutes}
     */
    private String sequenceKey;

    private LocalDateTime deletedAt;

}