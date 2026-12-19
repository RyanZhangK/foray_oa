package cn.iocoder.yudao.module.system.api.org.dto;

import lombok.Data;

/**
 * 组织成员在途任务交接 Response DTO
 */
@Data
public class OrgMemberHandoverRespDTO {

    /** 原处理人用户编号 */
    private Long oldAssigneeUserId;
    /** 流程实例编号 */
    private String processInstanceId;
    /** 是否发生改派；false 表示任务已由目标用户处理（幂等） */
    private Boolean changed;

}
