package cn.iocoder.yudao.module.system.api.org.dto;

import lombok.Data;

/**
 * 组织成员在途任务交接 Request DTO
 */
@Data
public class OrgMemberHandoverReqDTO {

    /** 操作人（组织管理员）用户编号 */
    private Long operatorUserId;
    /** 在途任务编号（BPM 任务 id） */
    private String taskId;
    /** 接收人用户编号 */
    private Long assigneeUserId;
    /** 交接原因 */
    private String reason;

}
