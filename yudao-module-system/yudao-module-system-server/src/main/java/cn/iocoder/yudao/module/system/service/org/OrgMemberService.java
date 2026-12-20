package cn.iocoder.yudao.module.system.service.org;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.system.controller.admin.member.vo.*;

/**
 * 组织成员 Service（OA-15）。
 *
 * <p>只做组织侧：在职通讯录、入队/转组/离队与审计、在途任务明确交接；
 * 角色授权仍由权限模块负责，不在这里授予或回收。</p>
 */
public interface OrgMemberService {

    /**
     * 在职成员分页（按当前登录人的部门数据范围过滤，仅返回必要通讯字段）
     */
    PageResult<OrgMemberRespVO> getMemberPage(OrgMemberPageReqVO pageVO);

    /**
     * 入队：绑定已有账号到部门，或按账号信息创建新用户。不授予角色。
     *
     * @return 用户编号
     */
    Long join(OrgMemberJoinReqVO reqVO);

    /**
     * 转组：即时更新部门；权限与数据范围随新部门实时生效，不需重新登录。
     *
     * @return 是否发生变更（已在目标部门时为 false，幂等）
     */
    boolean transfer(OrgMemberTransferReqVO reqVO);

    /**
     * 离队：停用账号、保留用户行与历史、撤销旧会话 Token；在途任务不自动改派。
     *
     * @return 是否发生变更（已停用时为 false，幂等）
     */
    boolean leave(OrgMemberLeaveReqVO reqVO);

    /**
     * 明确交接一条在途任务（只改派、不审批、不改流程状态）。
     *
     * @return 是否发生改派（已是目标处理人时为 false，幂等）
     */
    boolean handover(OrgMemberHandoverReqVO reqVO);

    /**
     * 组织审计分页
     */
    PageResult<OrgMemberAuditRespVO> getAuditPage(Long userId, String action, Integer pageNo, Integer pageSize);

}
