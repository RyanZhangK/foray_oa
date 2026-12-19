package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationStatisticsRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementInvoiceMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.service.code.ProcurementCodeService;
import cn.iocoder.yudao.module.foray.procurement.service.item.ProcurementItemService;
import cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementCategoryEnum;
import cn.iocoder.yudao.module.foray.procurement.util.ForayProcurementCode;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.BAD_REQUEST;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception0;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 采购申请 Service 实现类
 *
 * 状态机（单一事实来源，前端不可写）：
 * <pre>
 *   DRAFT ──提交──> SUBMITTED ──BPM RUNNING──> APPROVING ──BPM APPROVE──> APPROVED ──采购完成──> PURCHASED ──关闭──> CLOSED
 *      │                 │                          │                       │
 *      └──删除──> (删)   └──取消/BPM CANCEL──> CANCELLED                    └──关闭──> CLOSED
 *                        └──BPM REJECT──> REJECTED ──再提交──> SUBMITTED
 * </pre>
 *
 * @author foray
 */
@Service
@Slf4j
public class ProcurementApplicationServiceImpl implements ProcurementApplicationService {

    @Resource
    private ProcurementApplicationMapper applicationMapper;
    @Resource
    private ProcurementInvoiceMapper invoiceMapper;
    @Resource
    private ProcurementItemService itemService;
    @Resource
    private ProcurementCodeService codeService;
    @Resource
    private ProcurementBpmGateway bpmGateway;
    @Resource
    private ProcurementApplicationDbAccess applicationDbAccess;
    @Resource
    private ProcurementDataScopeResolver dataScopeResolver;
    @Resource
    private ProcurementReconcileProcessor reconcileProcessor;

    // ========== 草稿维护 ==========

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createApplication(Long startUserId, Long deptId, ProcurementApplicationSaveVO saveVO) {
        validateSeasonAndCategory(saveVO);
        // 1. 服务端取号（并发安全）
        String applicationNo = codeService.generateApplicationNo(saveVO.getSeason(), saveVO.getCategory1());
        // 2. 新增申请：金额稍后由明细汇总，这里先占 0
        ProcurementApplicationDO application = ProcurementApplicationDO.builder()
                .applicationNo(applicationNo)
                .season(ForayProcurementCode.seasonPart(saveVO.getSeason()))
                .category1(saveVO.getCategory1().trim())
                .remark(saveVO.getRemark())
                .totalAmount(BigDecimal.ZERO.setScale(2))
                .businessStatus(ProcurementBusinessStatusEnum.DRAFT.getStatus())
                .startUserId(startUserId)
                .deptId(deptId)
                .deptLeaderUserId(bpmGateway.resolveDeptLeader(deptId, startUserId))
                .build();
        applicationMapper.insert(application);
        // 3. 明细 + 汇总金额
        BigDecimal totalAmount = itemService.replaceItems(application.getId(), saveVO.getItems());
        updateApplicationTotalAmount(application.getId(), totalAmount);
        return application.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateApplication(Long startUserId, ProcurementApplicationSaveVO saveVO) {
        ProcurementApplicationDO application = validateApplicationExists(saveVO.getId());
        validateOwner(application, startUserId);
        if (!ProcurementBusinessStatusEnum.isEditable(application.getBusinessStatus())) {
            throw exception(ProcurementBusinessStatusEnum.isInProcess(application.getBusinessStatus())
                    ? APPLICATION_UPDATE_FAIL_APPROVING : APPLICATION_UPDATE_FAIL_SUBMITTED,
                    application.getApplicationNo());
        }
        validateSeasonAndCategory(saveVO);
        // 赛季 / 分类变了要重新取号，保证「编号里的赛季和分类」始终与单据一致
        String seasonPart = ForayProcurementCode.seasonPart(saveVO.getSeason());
        String category1 = saveVO.getCategory1().trim();
        ProcurementApplicationDO updateObj = ProcurementApplicationDO.builder()
                .id(application.getId())
                .season(seasonPart)
                .category1(category1)
                .remark(saveVO.getRemark())
                .build();
        if (!Objects.equals(application.getSeason(), seasonPart)
                || !Objects.equals(application.getCategory1(), category1)) {
            // 赛季/分类变更：重新取号（旧号作废，历史以新号为准；新号同样受唯一索引保护）
            updateObj.setApplicationNo(codeService.generateApplicationNo(seasonPart, category1));
        }
        applicationMapper.updateById(updateObj);
        // 明细整体替换并汇总
        BigDecimal totalAmount = itemService.replaceItems(application.getId(), saveVO.getItems());
        updateApplicationTotalAmount(application.getId(), totalAmount);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteApplication(Long startUserId, Long id) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        validateOwner(application, startUserId);
        if (ProcurementBusinessStatusEnum.isSubmitted(application.getBusinessStatus())) {
            throw exception(APPLICATION_DELETE_FAIL_SUBMITTED, application.getApplicationNo());
        }
        deleteApplication0(application);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteApplicationList(Long startUserId, Collection<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }
        for (Long id : ids) {
            deleteApplication(startUserId, id);
        }
    }

    private void deleteApplication0(ProcurementApplicationDO application) {
        itemService.deleteByApplicationId(application.getId());
        invoiceMapper.deleteByApplicationId(application.getId());
        applicationMapper.deleteById(application.getId());
    }

    // ========== 查询 ==========

    @Override
    public ProcurementApplicationDO getApplication(Long id) {
        return applicationMapper.selectById(id);
    }

    @Override
    public ProcurementApplicationDO getApplicationForUser(Long id, Long loginUserId) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        if (!canReadApplication(application, loginUserId)) {
            throw exception(APPLICATION_NOT_OWNER);
        }
        return application;
    }

    @Override
    public ProcurementApplicationDO getOwnedApplication(Long id, Long loginUserId) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        validateOwner(application, loginUserId);
        return application;
    }

    @Override
    public boolean canReadApplication(ProcurementApplicationDO application, Long loginUserId) {
        if (application == null) {
            return false;
        }
        return dataScopeResolver.resolve(loginUserId).canRead(application);
    }

    @Override
    public PageResult<ProcurementApplicationDO> getApplicationPage(ProcurementApplicationPageReqVO reqVO,
                                                                   Long loginUserId) {
        validateStatusFilter(reqVO);
        ProcurementDataScope scope = dataScopeResolver.resolve(loginUserId);
        return applicationMapper.selectPage(reqVO, scope);
    }

    @Override
    public ProcurementApplicationStatisticsRespVO getApplicationStatistics(ProcurementApplicationPageReqVO reqVO,
                                                                           Long loginUserId) {
        validateStatusFilter(reqVO);
        ProcurementDataScope scope = dataScopeResolver.resolve(loginUserId);
        Map<String, Object> row = applicationMapper.selectStatistics(reqVO, scope);
        return buildStatistics(row);
    }

    @Override
    public ProcurementReconcileRespVO reconcile(ProcurementReconcileReqVO reqVO, Long loginUserId) {
        return reconcileProcessor.reconcile(reqVO, loginUserId);
    }

    @Override
    public List<ProcurementApplicationDO> getApplicationList(Collection<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return List.of();
        }
        return applicationMapper.selectByIds(ids);
    }

    @Override
    public List<Long> getReadableApplicationIds(Long loginUserId) {
        ProcurementDataScope scope = dataScopeResolver.resolve(loginUserId);
        return applicationMapper.selectIdsByScope(scope);
    }

    // ========== 审批流程 ==========

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String submitApplication(Long loginUserId, Long id, String reason) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        validateOwner(application, loginUserId);
        // 1. 状态前置校验：只有草稿 / 已驳回可以提交。
        //    草稿必须没有实例号（异常数据直接拒绝，避免无条件覆盖）；
        //    已驳回允许保留旧实例号，在提交时按「REJECTED + 旧实例号」做原子条件占位（OA-06），
        //    旧实例的迟到事件因实例号不匹配会被忽略。
        if (!ProcurementBusinessStatusEnum.isEditable(application.getBusinessStatus())) {
            throw exception(APPLICATION_SUBMIT_STATUS_INVALID, application.getApplicationNo(),
                    application.getBusinessStatus());
        }
        String previousProcessInstanceId = application.getProcessInstanceId();
        boolean fromDraft = Objects.equals(application.getBusinessStatus(),
                ProcurementBusinessStatusEnum.DRAFT.getStatus());
        if (fromDraft && previousProcessInstanceId != null) {
            throw exception(APPLICATION_SUBMIT_PROCESS_EXISTS, application.getApplicationNo());
        }
        // 2. 提交前重算金额，杜绝「草稿里金额被绕过接口改过」
        BigDecimal totalAmount = itemService.calculateTotalAmount(application.getId());
        if (totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw exception(APPLICATION_ITEM_EMPTY, application.getApplicationNo());
        }
        updateApplicationTotalAmount(application.getId(), totalAmount);
        application.setTotalAmount(totalAmount);
        if (application.getDeptLeaderUserId() == null) {
            Long leader = bpmGateway.resolveDeptLeader(application.getDeptId(), application.getStartUserId());
            application.setDeptLeaderUserId(leader);
            if (leader != null) {
                applicationMapper.updateById(ProcurementApplicationDO.builder()
                        .id(application.getId()).deptLeaderUserId(leader).build());
            }
        }
        // 3. 防重复提交：条件占位并同时把状态推进到 SUBMITTED。
        //    草稿：NULL → SUBMITTING；已驳回：REJECTED + 旧实例号 → SUBMITTING（并发提交只有一个能占位成功）。
        String placeholder = ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER;
        boolean occupied = fromDraft
                ? applicationDbAccess.occupyProcessInstanceId(application.getId(), placeholder)
                : applicationDbAccess.occupyProcessInstanceIdFromRejected(application.getId(),
                previousProcessInstanceId, placeholder);
        if (!occupied) {
            throw exception(APPLICATION_SUBMIT_PROCESS_EXISTS, application.getApplicationNo());
        }
        application.setProcessInstanceId(ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER);
        application.setBusinessStatus(ProcurementBusinessStatusEnum.SUBMITTED.getStatus());
        // 4. 调 BPM（异常 → 事务回滚 → 占位与状态一起撤销）
        String processInstanceId = bpmGateway.startProcess(application, application.getDeptLeaderUserId());
        // 5. 回填真实实例号
        if (!applicationDbAccess.fillProcessInstanceId(application.getId(),
                ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER, processInstanceId)) {
            log.error("[submitApplication][申请({}) 回填流程实例({}) 失败]", application.getApplicationNo(), processInstanceId);
            throw exception(APPLICATION_SUBMIT_BPM_ERROR, application.getApplicationNo(), "回填流程实例编号失败");
        }
        log.info("[submitApplication][申请({}) 提交成功：processInstanceId({}) reason({})]",
                application.getApplicationNo(), processInstanceId, reason);
        return processInstanceId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelApplication(Long loginUserId, Long id, String reason) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        validateOwner(application, loginUserId);
        if (!ProcurementBusinessStatusEnum.isInProcess(application.getBusinessStatus())) {
            throw exception(APPLICATION_CANCEL_STATUS_INVALID, application.getApplicationNo(),
                    application.getBusinessStatus());
        }
        String processInstanceId = application.getProcessInstanceId();
        if (processInstanceId == null || ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER.equals(processInstanceId)) {
            // 占位中的单据：直接本地撤销
            applicationDbAccess.clearProcessInstanceId(application.getId(), ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER);
            return;
        }
        // 先取消 BPM，失败则不落本地状态，避免「本地取消了、BPM 还在审批」
        bpmGateway.cancelProcess(application, reason);
        // BPM 取消会投递 CANCEL 事件；这里再做一次条件更新兜底（同一次操作两次写入都是幂等的）
        boolean updated = applicationDbAccess.updateStatusByProcessInstance(application.getId(), processInstanceId,
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), reason != null ? reason : "申请人撤销");
        if (!updated) {
            log.info("[cancelApplication][申请({}) 已被其它事件处理，忽略]", application.getApplicationNo());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void purchaseApplication(Long loginUserId, Long id, String remark) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        // 采购完成是「仓库 / 采购维护角色」的职责，权限码 foray:procurement:purchase 已在 Controller 上把关，
        // 这里不再校验本人，否则非申请人无法把别人审批通过的单据推进到「已采购」。
        if (applicationMapper.updatePurchased(id) <= 0) {
            throw exception(APPLICATION_CALLBACK_STATUS_INVALID, application.getApplicationNo(),
                    application.getBusinessStatus());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void closeApplication(Long loginUserId, Long id, String reason) {
        ProcurementApplicationDO application = validateApplicationExists(id);
        validateOwner(application, loginUserId);
        if (applicationMapper.updateClosed(id) <= 0) {
            throw exception(APPLICATION_CALLBACK_STATUS_INVALID, application.getApplicationNo(),
                    application.getBusinessStatus());
        }
    }

    // ========== BPM 回调 ==========

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateApplicationStatusByProcessInstance(String processInstanceId, String businessKey,
                                                             Integer businessStatus, String reason) {
        if (processInstanceId == null || processInstanceId.isEmpty()) {
            log.warn("[updateApplicationStatusByProcessInstance][流程实例编号为空，忽略]");
            return false;
        }
        ProcurementApplicationDO application = applicationMapper.selectByProcessInstanceId(processInstanceId);
        if (application == null) {
            log.warn("[updateApplicationStatusByProcessInstance][流程实例({}) 未关联到任何采购申请，忽略]", processInstanceId);
            return false;
        }
        // businessKey 与申请编号再比对一次（双保险）
        if (businessKey != null && !businessKey.isBlank()
                && !businessKey.equals(application.getApplicationNo())) {
            log.warn("[updateApplicationStatusByProcessInstance][流程({}) businessKey({}) 与申请({}) 不匹配，忽略]",
                    processInstanceId, businessKey, application.getApplicationNo());
            return false;
        }
        // target 已经是采购业务状态（listener 已用 BpmProcessInstanceStatusEnum → ProcurementBusinessStatusEnum 映射过一次），
        // 这里**绝不能**再走 ProcurementBpmGateway.mapStatus，它按 BPM 状态取值映射：
        // 业务状态 APPROVED(3) 会被误判为 BpmProcessInstanceStatusEnum.REJECT(3)，从而写成 REJECTED(4)。
        if (businessStatus == null) {
            return false;
        }
        ProcurementBusinessStatusEnum target = ProcurementBusinessStatusEnum.valueOf(businessStatus);
        if (target == null) {
            return false;
        }
        if (target == ProcurementBusinessStatusEnum.APPROVING) {
            // RUNNING：只在 SUBMITTED 时推进；已经是 APPROVING 则属于重放，返回 false
            boolean updated = applicationDbAccess.markApproving(application.getId(), processInstanceId);
            log.info("[updateApplicationStatusByProcessInstance][申请({}) SUBMITTED→APPROVING：{}]",
                    application.getApplicationNo(), updated);
            return updated;
        }
        // 终结态：条件更新（实例号匹配 + 状态仍在审批中），重放返回 0 行
        boolean updated = applicationDbAccess.updateStatusByProcessInstance(application.getId(), processInstanceId,
                target.getStatus(), reason);
        if (!updated) {
            log.info("[updateApplicationStatusByProcessInstance][申请({}) 状态({}) → {} 未生效（已处理过或实例不匹配）]",
                    application.getApplicationNo(), application.getBusinessStatus(), target.getDesc());
        }
        return updated;
    }

    @Override
    public void updateTotalAmount(Long applicationId) {
        BigDecimal totalAmount = itemService.calculateTotalAmount(applicationId);
        updateApplicationTotalAmount(applicationId, totalAmount);
    }

    @Override
    public ProcurementApplicationDO validateEditable(Long applicationId) {
        ProcurementApplicationDO application = validateApplicationExists(applicationId);
        if (!ProcurementBusinessStatusEnum.isEditable(application.getBusinessStatus())) {
            throw exception(ProcurementBusinessStatusEnum.isInProcess(application.getBusinessStatus())
                    ? APPLICATION_UPDATE_FAIL_APPROVING : APPLICATION_UPDATE_FAIL_SUBMITTED,
                    application.getApplicationNo());
        }
        return application;
    }

    // ========== 私有方法 ==========

    private void updateApplicationTotalAmount(Long applicationId, BigDecimal totalAmount) {
        applicationMapper.updateById(ProcurementApplicationDO.builder()
                .id(applicationId)
                .totalAmount(totalAmount)
                .build());
    }

    private ProcurementApplicationDO validateApplicationExists(Long id) {
        ProcurementApplicationDO application = id != null ? applicationMapper.selectById(id) : null;
        if (application == null) {
            throw exception(APPLICATION_NOT_EXISTS);
        }
        return application;
    }

    /**
     * 数据归属校验：只有申请人本人（或拥有查看全部权限的管理员）操作自己的单据
     */
    private static void validateOwner(ProcurementApplicationDO application, Long loginUserId) {
        Long current = loginUserId != null ? loginUserId : SecurityFrameworkUtils.getLoginUserId();
        if (current != null && !Objects.equals(application.getStartUserId(), current)) {
            throw exception(APPLICATION_NOT_OWNER);
        }
    }

    /**
     * 业务状态过滤校验（OA-04）：
     * <ul>
     *   <li>businessStatuses 为空 = 不过滤（按未出现处理）；</li>
     *   <li>非空时每个值必须是 0..7，否则 400；</li>
     *   <li>单值 businessStatus 与多值同时出现时，仅当多值恰为该单值（集合相同）才允许，否则 400。</li>
     * </ul>
     */
    private static void validateStatusFilter(ProcurementApplicationPageReqVO reqVO) {
        if (reqVO == null) {
            return;
        }
        Integer single = reqVO.getBusinessStatus();
        List<Integer> statuses = reqVO.getBusinessStatuses();
        if (statuses != null && !statuses.isEmpty()) {
            for (Integer status : statuses) {
                if (ProcurementBusinessStatusEnum.valueOf(status) == null) {
                    throw exception0(BAD_REQUEST.getCode(), "businessStatuses 含非法业务状态: " + status);
                }
            }
            if (single != null && !(statuses.size() == 1 && Objects.equals(statuses.get(0), single))) {
                throw exception0(BAD_REQUEST.getCode(), "businessStatus 与 businessStatuses 同时出现且集合不一致");
            }
            return;
        }
        if (single != null && ProcurementBusinessStatusEnum.valueOf(single) == null) {
            throw exception0(BAD_REQUEST.getCode(), "businessStatus 非法: " + single);
        }
    }

    /**
     * 把单条聚合 SQL 的 Map 结果装配为固定 8 项状态计数 + 在途/已审批汇总（OA-05/12）。
     */
    private static ProcurementApplicationStatisticsRespVO buildStatistics(Map<String, Object> row) {
        ProcurementApplicationStatisticsRespVO respVO = new ProcurementApplicationStatisticsRespVO();
        List<ProcurementApplicationStatisticsRespVO.StatusCount> statusCounts = new ArrayList<>(8);
        for (int status = 0; status < ProcurementBusinessStatusEnum.values().length; status++) {
            statusCounts.add(new ProcurementApplicationStatisticsRespVO.StatusCount(status,
                    longValue(row, "status" + status)));
        }
        respVO.setTotalCount(longValue(row, "totalCount"));
        respVO.setStatusCounts(statusCounts);
        respVO.setInFlightCount(longValue(row, "status1") + longValue(row, "status2"));
        respVO.setApprovedCount(longValue(row, "status3") + longValue(row, "status6")
                + longValue(row, "status7"));
        Object amount = findValue(row, "approvedAmount");
        BigDecimal approvedAmount = amount == null ? BigDecimal.ZERO : toDecimal(amount);
        respVO.setApprovedAmount(approvedAmount.setScale(2, RoundingMode.HALF_UP).toPlainString());
        return respVO;
    }

    private static Object findValue(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        if (row.containsKey(key)) {
            return row.get(key);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static long longValue(Map<String, Object> row, String key) {
        Object value = findValue(row, key);
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private static BigDecimal toDecimal(Object value) {
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof Number) {
            return new BigDecimal(value.toString());
        }
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static void validateSeasonAndCategory(ProcurementApplicationSaveVO saveVO) {
        if (saveVO.getSeason() == null || saveVO.getSeason().isBlank()) {
            throw exception(APPLICATION_SEASON_INVALID);
        }
        if (ForayProcurementCategoryEnum.of(saveVO.getCategory1()) == null) {
            throw exception(APPLICATION_CATEGORY_INVALID, saveVO.getCategory1());
        }
        if (CollectionUtils.isEmpty(saveVO.getItems())) {
            throw exception(APPLICATION_ITEM_EMPTY, "-");
        }
    }

}