package cn.iocoder.yudao.module.foray.schedule.api.schedule.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 日程参与人 DTO（供其它 foray 模块查询「某人在某时间段有没有日程」）。
 *
 * @author foray
 */
@Data
public class ForayScheduleParticipantRespDTO implements Serializable {

    /**
     * 参与人记录编号
     */
    private Long participantId;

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

}