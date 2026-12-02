package cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleReminderDO;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayReminderStatusEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 日程提醒 Mapper —— Job 幂等的<b>核心</b>。
 *
 * <p>幂等靠三层，缺一不可：
 * <ol>
 *   <li><b>唯一键</b>：同一日程同一提前量只有一条有效提醒（{@code uk_schedule_advance}），
 *       重复建提醒直接撞键，不会出现「一条日程发两次」；</li>
 *   <li><b>抢占式 CAS</b>：{@link #claim} 把状态从「待发送」改成「发送中」，
 *       条件里带上被读到的那份状态与触发时刻——两个 Job 实例同时到点，只有一个能改成功；</li>
 *   <li><b>状态机</b>：只有「待发送 / 失败待重试」能被领取；「发送中」被再次领取会被 WHERE 挡掉，
 *       所以 Job 重启后既不会重复发，也不会把卡在「发送中」的记录当成待发。</li>
 * </ol>
 *
 * <p>所有 {@code claim / markXxx} 都是<b>按编号 + 期望状态</b>更新的窄语句，返回影响行数；
 * 调用方必须按「影响 0 行 = 别人抢先了」处理，不能当成无条件成功。
 *
 * @author foray
 */
@Mapper
public interface ForayScheduleReminderMapper extends BaseMapperX<ForayScheduleReminderDO> {

    default List<ForayScheduleReminderDO> selectListByScheduleId(Long scheduleId) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleReminderDO>()
                .eq(ForayScheduleReminderDO::getScheduleId, scheduleId)
                .orderByAsc(ForayScheduleReminderDO::getTriggerTime));
    }

    default List<ForayScheduleReminderDO> selectPendingList(Long scheduleId) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleReminderDO>()
                .eq(ForayScheduleReminderDO::getScheduleId, scheduleId)
                .eq(ForayScheduleReminderDO::getStatus, ForayReminderStatusEnum.PENDING.getStatus()));
    }

    /**
     * 取本批待投放的候选：待发送且已到点，或失败且已到重试时刻。
     *
     * <p>只取 id，真正的状态迁移在 {@link #claim} 里做，避免「查到就是我的」这种竞态。
     */
    @Select("SELECT r.id FROM foray_schedule_reminder r " +
            "WHERE r.deleted = 0 AND ( " +
            "  (r.status = 0 AND r.trigger_time <= #{now}) " +
            "  OR (r.status = 3 AND r.retry_count < #{maxRetry} " +
            "      AND (r.next_retry_time IS NULL OR r.next_retry_time <= #{now})) " +
            ") ORDER BY r.trigger_time ASC, r.id ASC LIMIT #{limit}")
    List<Long> selectDueIds(@Param("now") LocalDateTime now,
                            @Param("maxRetry") Integer maxRetry,
                            @Param("limit") Integer limit);

    /**
     * 抢占：{@code 待发送/失败待重试 → 发送中}。返回 1 表示本次调用者获得发送权。
     *
     * <p>WHERE 里同时比对 {@code status} 与 {@code trigger_time}：即便在读取候选之后
     * 发生了改期（triggerTime 被重建成未来时刻）或人工取消，这里也会落空，不会误发一条过期提醒。
     */
    @Update("UPDATE foray_schedule_reminder SET status = 1, update_time = #{now} " +
            "WHERE id = #{id} AND deleted = 0 " +
            "AND ( (status = 0 AND trigger_time <= #{now}) " +
            "   OR (status = 3 AND retry_count < #{maxRetry} " +
            "        AND (next_retry_time IS NULL OR next_retry_time <= #{now})) )")
    int claim(@Param("id") Long id,
              @Param("now") LocalDateTime now,
              @Param("maxRetry") Integer maxRetry);

    /**
     * 发送成功：{@code 发送中 → 已发送}。
     */
    @Update("UPDATE foray_schedule_reminder SET status = 2, sent_time = #{now}, last_error = NULL, " +
            "next_retry_time = NULL, update_time = #{now} WHERE id = #{id} AND deleted = 0 AND status = 1")
    int markSent(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 发送失败：{@code 发送中 → 失败}，并登记下次重试时刻。重试次数用 {@code retry_count + 1} 自增，
     * 不读后写，避免并发覆盖。
     */
    @Update("UPDATE foray_schedule_reminder SET status = 3, retry_count = retry_count + 1, " +
            "next_retry_time = #{nextRetryTime}, last_error = #{lastError}, update_time = #{now} " +
            "WHERE id = #{id} AND deleted = 0 AND status = 1")
    int markFailed(@Param("id") Long id,
                   @Param("nextRetryTime") LocalDateTime nextRetryTime,
                   @Param("lastError") String lastError,
                   @Param("now") LocalDateTime now);

    /**
     * 失败且重试耗尽：{@code 发送中 → 失败}，不再排下次重试。
     */
    @Update("UPDATE foray_schedule_reminder SET status = 3, retry_count = retry_count + 1, " +
            "next_retry_time = NULL, last_error = #{lastError}, update_time = #{now} " +
            "WHERE id = #{id} AND deleted = 0 AND status = 1")
    int markFailedGiveUp(@Param("id") Long id,
                         @Param("lastError") String lastError,
                         @Param("now") LocalDateTime now);

    /**
     * 作废：{@code 待发送/失败 → 已取消}。日程改期、取消、删除时调用。
     *
     * <p>不碰「发送中」：那一刻可能已经被别的线程领走并在发，强行改状态会让审计失真；
     * 发送成功时还会再校验一次日程有效性。
     *
     * <p><b>必须同时改写 {@code sequence_key}</b>：唯一键是 {@code uk_schedule_advance
     * (sequence_key, deleted)}，而逻辑删除走的是 {@code deleted} 列——本方法只把 {@code status}
     * 置成「已取消」，{@code deleted} 仍是 0。若不改写 sequence_key，被作废的行会继续占着
     * {@code scheduleId_advanceMinutes} 这个键，{@code rebuildReminder} 紧接着插入同键新行时
     * 就撞唯一键（{@code Duplicate entry '3_0-0'}），表现为「改一次日程时间就 500」。
     * 拼接作废时间让键唯一，同时保留原值可读，审计上仍能看出它原本属于哪个提前量。
     *
     * <p>拼出来的键长度约 42（原键 ≤ 20 + '#' + 20 位时间戳 + '#' + id），列宽 64 足够，
     * 且实例默认开着 {@code STRICT_TRANS_TABLES}，超长会直接报错而不是静默截断。
     */
    @Update("UPDATE foray_schedule_reminder "
            + "SET status = 4, update_time = #{now}, "
            + "    sequence_key = CONCAT(sequence_key, '#', DATE_FORMAT(#{now}, '%Y%m%d%H%i%s%f'), '#', id) "
            + "WHERE schedule_id = #{scheduleId} AND deleted = 0 AND status IN (0, 3)")
    int cancelByScheduleId(@Param("scheduleId") Long scheduleId, @Param("now") LocalDateTime now);

    /**
     * 把卡在「发送中」超过阈值的历史记录拉回「待发送」，防止进程崩溃导致提醒永久丢失。
     *
     * <p>阈值取 {@code #{stuckBefore}} 之前的记录；因为 {@code retry_count} 不增加，
     * 反复崩溃也不会被重试次数限制掉——这是「至少一次投递」与「不丢提醒」之间的取舍点。
     */
    @Update("UPDATE foray_schedule_reminder SET status = 0, update_time = #{now} " +
            "WHERE deleted = 0 AND status = 1 AND update_time < #{stuckBefore}")
    int resetStuckSending(@Param("now") LocalDateTime now, @Param("stuckBefore") LocalDateTime stuckBefore);

    /**
     * 逻辑删除某日程下的提醒（重建前先作废并删除，唯一键不会互相挡）。
     *
     * <p><b>必须同时改写 {@code sequence_key}</b>：唯一键是 {@code (sequence_key, deleted)}，
     * 若逻辑删除只置 {@code deleted = 1} 而不动 {@code sequence_key}，
     * 同一日程的同一提前量第二次被删除时，旧行已经是 {@code (key, 1)}，再删就会撞键。
     * 拼接时间戳与主键的两段后缀保证每次删除都得到唯一键值。
     */
    @Update("UPDATE foray_schedule_reminder "
            + "SET deleted = 1, update_time = #{now}, "
            + "    sequence_key = CONCAT(sequence_key, '#', DATE_FORMAT(#{now}, '%Y%m%d%H%i%s%f'), '#', id) "
            + "WHERE schedule_id = #{scheduleId} AND deleted = 0")
    int logicalDeleteByScheduleId(@Param("scheduleId") Long scheduleId, @Param("now") LocalDateTime now);

}