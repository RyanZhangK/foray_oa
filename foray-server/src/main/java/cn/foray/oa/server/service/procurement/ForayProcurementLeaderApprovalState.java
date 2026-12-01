package cn.foray.oa.server.service.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveLogRespVO;

/**
 * 组长审批三态的推导规则（筛选用 {@code ForayProcurementMapper}，展示用 {@code ForayProcurementServiceImpl}）。
 *
 * <p>库里的 {@code foray_procurement.leader_approval} 是 {@code BIT(1) NOT NULL}，
 * 「已退回」与「未批复」都是 0；「退回」这件事只记在审批日志的 {@code result = 2} 上。
 * 所以对外三态必须由「审批位 + 最近一条日志」联合推导，本类是这个推导的唯一落点——
 * 筛选（列表 query）和展示（RespVO 字段）必须用同一份规则，否则会出现
 * 「按退回筛得出来、行上却显示待批」这种对不上的情况。
 */
public final class ForayProcurementLeaderApprovalState {

    private ForayProcurementLeaderApprovalState() {
    }

    /**
     * 推导三态。
     *
     * @param leaderApproval    采购单的审批位：{@code true} 已通过
     * @param latestLogResult   最近一条审批日志的结论，无日志给 {@code null}
     * @return 0 未批复 / 1 已通过 / 2 已退回
     */
    public static int stateOf(Boolean leaderApproval, Integer latestLogResult) {
        if (Boolean.TRUE.equals(leaderApproval)) {
            return ForayProcurementPageReqVO.LEADER_APPROVAL_APPROVED;
        }
        if (latestLogResult != null && latestLogResult == ForayProcurementApproveLogRespVO.RESULT_REJECT) {
            return ForayProcurementPageReqVO.LEADER_APPROVAL_REJECTED;
        }
        return ForayProcurementPageReqVO.LEADER_APPROVAL_PENDING;
    }

}