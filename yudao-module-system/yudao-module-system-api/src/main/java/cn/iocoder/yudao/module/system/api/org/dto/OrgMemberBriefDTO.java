package cn.iocoder.yudao.module.system.api.org.dto;

import lombok.Data;

/**
 * 组织成员精简信息（OA-30/31 热力图成员选择器）。
 */
@Data
public class OrgMemberBriefDTO {

    private Long userId;

    private String nickname;

    private Long deptId;

    private String deptName;

    /**
     * system_users.status：0 启用、1 停用
     */
    private Integer userStatus;

}
