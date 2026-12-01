package cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 日程参与人 DO（表 {@code foray_schedule_participant}）。
 *
 * <p>一人一日程一行；角色见 {@link cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum}。
 *
 * <p><b>唯一性</b>由两条「逻辑删除感知」的唯一键保证（删除时列被改成 {@code 编号_deleted到的时间}）：
 * <ul>
 *   <li>{@code uk_participant_schedule_user}：同一日程同一用户只有一条有效记录——防止重复加人导致重复发提醒；</li>
 *   <li>{@code uk_participant_primary_owner}：同一日程只有一个有效的 OWNER——防止负责人被并发改成两个。</li>
 * </ul>
 *
 * @author foray
 */
@TableName("foray_schedule_participant")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayScheduleParticipantDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 日程编号
     */
    private Long scheduleId;

    /**
     * 用户编号
     */
    private Long userId;

    /**
     * 角色：1 负责人 / 2 参与人 / 3 关注者
     */
    private Integer role;

    /**
     * 逻辑删除感知的唯一键辅助列：{@code role = OWNER ? scheduleId : 0}
     */
    private Long primaryOwner;

    /**
     * 逻辑删除感知的唯一键辅助列：{@code scheduleId_deletedAtMillis}，删除时改写
     */
    private String userKey;

    private LocalDateTime deletedAt;

}