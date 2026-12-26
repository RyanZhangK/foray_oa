package cn.iocoder.yudao.module.system.api.org.dto;

import lombok.Data;

import java.util.List;

/**
 * 组织成员当前状态与入队/离队事件（OA-30/31）。
 */
@Data
public class OrgMemberStatusRespDTO {

    /**
     * system_users.status：0 启用、1 停用；用户不存在时为 null
     */
    private Integer userStatus;

    /**
     * 当前部门编号；用户不存在或未分配部门时为 null
     */
    private Long deptId;

    /**
     * JOIN/LEAVE 审计事件，按发生时间、id 升序
     */
    private List<OrgMemberEventDTO> events;

}
