package cn.iocoder.yudao.module.system.api.org.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 组织成员入队/离队审计事件（OA-30/31）。
 */
@Data
public class OrgMemberEventDTO {

    /**
     * 动作：JOIN 入队、LEAVE 离队
     */
    private String action;

    /**
     * 发生时间（foray_member_audit.create_time）
     */
    private LocalDateTime happenedAt;

}
