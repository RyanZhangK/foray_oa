package cn.iocoder.yudao.module.system.api.org;

import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverReqDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverRespDTO;

/**
 * 组织成员在途任务交接 API（OA-15）。
 *
 * <p>组织管理权限只负责“明确交接”，由 BPM 模块完成实时改派；
 * 该动作不审批、不改流程状态，也不改变任何任务的处理结果。</p>
 */
public interface OrgMemberHandoverApi {

    /**
     * 管理员明确交接一条在途任务给新的处理人。
     *
     * @param reqDTO 交接请求
     * @return 交接结果（原处理人、流程实例、是否发生改派）
     */
    OrgMemberHandoverRespDTO handoverTask(OrgMemberHandoverReqDTO reqDTO);

}
