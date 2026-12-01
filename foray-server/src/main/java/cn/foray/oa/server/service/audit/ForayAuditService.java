package cn.foray.oa.server.service.audit;

import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogPageReqVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditLogRespVO;
import cn.foray.oa.server.controller.admin.audit.vo.ForayAuditRestoreRespVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

/**
 * 操作审计：查询 + 白名单恢复。
 */
public interface ForayAuditService {

    /**
     * 条件分页。每条记录都带 {@code restorable}，前端据此决定按钮是否可点。
     */
    PageResult<ForayAuditLogRespVO> getAuditLogPage(ForayAuditLogPageReqVO reqVO);

    /**
     * 按日志 id 恢复目标记录到「变更前」快照。
     *
     * <p>只支持白名单动作（{@code procurement.leader_approval} / {@code task.exec_status} /
     * {@code preference.update}）；其它动作抛 {@code 1_100_010_002}。
     * 恢复本身也会写一条 {@code <动作>.restore} 审计，且<b>不修改</b>原日志。
     */
    ForayAuditRestoreRespVO restore(Long id);

    /**
     * 该动作是否在白名单内（供 VO 填充与前端提示复用一个判断）。
     */
    boolean isRestorable(String action);

}