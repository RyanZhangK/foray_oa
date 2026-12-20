package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationStatisticsRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;

import java.util.Collection;
import java.util.List;

/**
 * 采购申请 Service 接口
 *
 * @author foray
 */
public interface ProcurementApplicationService {

    // ========== 草稿维护 ==========

    /**
     * 创建采购申请（草稿）；申请编号由服务端取号，金额由服务端按明细汇总
     *
     * @param startUserId 申请人用户编号
     * @param deptId      申请人部门编号
     * @param saveVO      保存参数
     * @return 申请编号
     */
    Long createApplication(Long startUserId, Long deptId, ProcurementApplicationSaveVO saveVO);

    /**
     * 修改采购申请（仅草稿 / 已驳回可改）；明细整体替换并重新汇总金额
     */
    void updateApplication(Long startUserId, ProcurementApplicationSaveVO saveVO);

    /**
     * 删除采购申请（仅草稿 / 已驳回）
     */
    void deleteApplication(Long startUserId, Long id);

    /**
     * 删除多个采购申请
     */
    void deleteApplicationList(Long startUserId, Collection<Long> ids);

    // ========== 查询 ==========

    ProcurementApplicationDO getApplication(Long id);

    /**
     * 获得采购申请（按统一数据范围校验可读：ALL / DEPT / SELF，见 OA-07）。
     * 不可见时沿用原有「无归属」异常语义。
     *
     * @param id          申请编号
     * @param loginUserId 当前登录用户
     */
    ProcurementApplicationDO getApplicationForUser(Long id, Long loginUserId);

    /**
     * 获得采购申请并校验「本人所有」（写操作 / 提交 / 发票维护使用，不因读范围放宽而放宽写权限）。
     */
    ProcurementApplicationDO getOwnedApplication(Long id, Long loginUserId);

    /**
     * 申请是否落在当前登录用户的统一读范围内（列表/详情/统计/发票共用同一函数）。
     */
    boolean canReadApplication(ProcurementApplicationDO application, Long loginUserId);

    /**
     * 采购申请分页（按统一数据范围收窄）。
     */
    PageResult<ProcurementApplicationDO> getApplicationPage(ProcurementApplicationPageReqVO reqVO, Long loginUserId);

    /**
     * 采购申请统计（与列表同过滤条件、同数据范围、同 where 的全量聚合，OA-05/12）。
     */
    ProcurementApplicationStatisticsRespVO getApplicationStatistics(ProcurementApplicationPageReqVO reqVO,
                                                                    Long loginUserId);

    List<ProcurementApplicationDO> getApplicationList(Collection<Long> ids);

    /**
     * 当前登录用户数据范围内可见的申请编号列表（发票分页按范围过滤用，OA-07）。
     */
    List<Long> getReadableApplicationIds(Long loginUserId);

    // ========== 审批流程 ==========

    /**
     * 提交审批：占用流程实例号 → 调 BPM 发起 → 回填真实实例号
     *
     * @return 流程实例编号
     */
    String submitApplication(Long loginUserId, Long id, String reason);

    /**
     * 取消审批（申请人主动撤销），BPM 流程同时取消
     */
    void cancelApplication(Long loginUserId, Long id, String reason);

    /**
     * 完成采购（APPROVED → PURCHASED）
     */
    void purchaseApplication(Long loginUserId, Long id, String remark);

    /**
     * 关闭申请（APPROVED / PURCHASED → CLOSED）
     */
    void closeApplication(Long loginUserId, Long id, String reason);

    // ========== BPM 回调 ==========

    /**
     * 按 BPM 流程实例编号回写采购业务状态（由 {@link ProcurementProcessStatusListener} 调用）
     *
     * <p><b>入参 {@code businessStatus} 必须是采购业务状态</b>（见 {@link ProcurementBusinessStatusEnum}），
     * 不是 BPM 流程实例状态。两者的枚举值在 2/3/4 上有重叠但语义不同：
     * 曾经把业务状态 APPROVED(3) 当成 BPM 状态再映射一次，结果按
     * {@code BpmProcessInstanceStatusEnum.REJECT(3)} 命中，审批通过被写成 REJECTED(4)。
     * 唯一允许做 BPM 状态 → 业务状态映射的位置是
     * {@link cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementBpmGateway#mapStatus(Integer)}，
     * 调用方映射好之后再进来。
     *
     * 幂等：同一事件重复投递、或实例号与库中不一致时，直接忽略并返回 false。
     *
     * @param processInstanceId 流程实例编号
     * @param businessKey       业务编号（采购申请编号），用于二次核对归属
     * @param businessStatus    目标采购业务状态，见 {@link ProcurementBusinessStatusEnum}
     * @param reason            审批意见
     * @return 是否真正更新了业务状态
     */
    boolean updateApplicationStatusByProcessInstance(String processInstanceId, String businessKey,
                                                     Integer businessStatus, String reason);

    // ========== 对账 ==========

    /**
     * 采购审批对账（OA-06）：只读 BPM 真值并修正本地可确定的偏差，不创建流程实例、不改金额。
     *
     * @param reqVO       对账参数（id 可选、dryRun 可选）
     * @param loginUserId 当前登录用户（审计）
     */
    ProcurementReconcileRespVO reconcile(ProcurementReconcileReqVO reqVO, Long loginUserId);

    /**
     * 更新合计金额（明细变更后回写）
     */
    void updateTotalAmount(Long applicationId);

    /**
     * 校验申请可编辑（草稿 / 已驳回），否则抛业务异常
     */
    ProcurementApplicationDO validateEditable(Long applicationId);

}