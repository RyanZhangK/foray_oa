package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceQueryRespDTO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementReconcileAuditDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementReconcileAuditMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.APPLICATION_NOT_EXISTS;

/**
 * 采购审批对账处理器（OA-06）。
 *
 * <p>只读 BPM 真值并修正本地可确定的偏差：
 * <ol>
 *   <li>核验租户、流程定义键 {@code foray_procurement}、业务键（申请编号）与实例代次；</li>
 *   <li>映射统一走 {@link ProcurementBpmGateway#mapStatus(Integer)}（本类只补充 NOT_START 视为在途）；</li>
 *   <li>出现多个实例/元数据不符等歧义只报告不写库；</li>
 *   <li>所有修复都带「当前状态 + 实例号」前置条件，重复执行幂等，且不创建流程实例、不改金额。</li>
 * </ol>
 *
 * @author foray
 */
@Component
@Slf4j
public class ProcurementReconcileProcessor {

    /**
     * 单次批量对账最多扫描的记录数；超出的部分通过 {@code remaining} 报告。
     */
    static final int MAX_SCAN = 200;

    @Resource
    private ProcurementApplicationMapper applicationMapper;
    @Resource
    private ProcurementApplicationDbAccess applicationDbAccess;
    @Resource
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Resource
    private ProcurementReconcileAuditMapper reconcileAuditMapper;
    /**
     * 单条修复（条件更新 + 审计）的本地事务边界：一条一个事务，审计写入失败（非重复键）时
     * 回滚该条修复并隔离该条异常，不影响其余候选；重复键说明审计已存在，更新照常提交。
     */
    @Resource
    private TransactionTemplate transactionTemplate;

    /**
     * 执行对账。
     *
     * @param reqVO          对账参数（id 可选、dryRun 可选）
     * @param operatorUserId 操作人（仅用于说明/日志）
     */
    public ProcurementReconcileRespVO reconcile(ProcurementReconcileReqVO reqVO, Long operatorUserId) {
        boolean dryRun = reqVO != null && Boolean.TRUE.equals(reqVO.getDryRun());
        List<ProcurementApplicationDO> candidates;
        int remaining = 0;
        if (reqVO != null && reqVO.getId() != null) {
            ProcurementApplicationDO application = applicationMapper.selectById(reqVO.getId());
            if (application == null) {
                throw exception(APPLICATION_NOT_EXISTS);
            }
            candidates = List.of(application);
        } else {
            long total = applicationMapper.selectReconcileCandidateCount();
            List<ProcurementApplicationDO> scanned = applicationMapper.selectReconcileCandidates(MAX_SCAN);
            candidates = scanned == null ? List.of() : scanned;
            remaining = (int) Math.max(0L, total - candidates.size());
        }
        List<ProcurementReconcileRespVO.Item> items = new ArrayList<>(candidates.size());
        int repaired = 0;
        int unchanged = 0;
        int unknown = 0;
        int conflicts = 0;
        for (ProcurementApplicationDO application : candidates) {
            ProcurementReconcileRespVO.Item item;
            try {
                item = reconcileOne(application, dryRun, operatorUserId);
            } catch (Exception ex) {
                // 逐条隔离：单条 DB/审计异常已回滚该条修复（见 transactionTemplate），其余候选继续对账
                log.error("[reconcile][申请({}) 对账处理异常，已隔离并继续]", application.getId(), ex);
                item = item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                        "对账处理异常，已隔离（该条修复已回滚）：" + ex.getClass().getSimpleName());
            }
            items.add(item);
            if (ProcurementReconcileRespVO.RESULT_REPAIRED.equals(item.getResult())) {
                repaired++;
            } else if (ProcurementReconcileRespVO.RESULT_UNCHANGED.equals(item.getResult())) {
                unchanged++;
            } else if (ProcurementReconcileRespVO.RESULT_UNKNOWN.equals(item.getResult())) {
                unknown++;
            } else {
                conflicts++;
            }
        }
        ProcurementReconcileRespVO respVO = new ProcurementReconcileRespVO();
        respVO.setChecked(items.size());
        respVO.setRepaired(repaired);
        respVO.setUnchanged(unchanged);
        respVO.setUnknown(unknown);
        respVO.setConflicts(conflicts);
        respVO.setRemaining(remaining);
        respVO.setItems(items);
        log.info("[reconcile][操作人({}) dryRun({}) 扫描 {} 条：修复 {}，不变 {}，未知 {}，冲突 {}，剩余 {}]",
                operatorUserId, dryRun, items.size(), repaired, unchanged, unknown, conflicts, remaining);
        return respVO;
    }

    // ==================== 单条对账 ====================

    private ProcurementReconcileRespVO.Item reconcileOne(ProcurementApplicationDO application, boolean dryRun,
                                                         Long operatorUserId) {
        Integer from = application.getBusinessStatus();
        String processInstanceId = application.getProcessInstanceId();
        boolean inProcess = ProcurementBusinessStatusEnum.isInProcess(from);
        // 占位（SUBMITTING）只有在途状态（1/2）才走「按 businessKey 回填」；草稿/驳回/取消/已审批类
        // 即使残留占位也属于损坏数据，按非在途报告（孤儿/冲突/未知），不得在 dryRun 报 REPAIRED
        // 而真实条件更新必不命中（R4，契约 §6.5 c）。
        if (inProcess && ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER.equals(processInstanceId)) {
            return reconcilePlaceholder(application, dryRun, operatorUserId);
        }
        if (inProcess) {
            return reconcileInFlight(application, processInstanceId, dryRun, operatorUserId);
        }
        if (from != null && (from == ProcurementBusinessStatusEnum.DRAFT.getStatus()
                || from == ProcurementBusinessStatusEnum.REJECTED.getStatus()
                || from == ProcurementBusinessStatusEnum.CANCELLED.getStatus())) {
            return reconcileNotInFlight(application, dryRun, operatorUserId);
        }
        return reconcileApprovedTerminal(application, processInstanceId);
    }

    /**
     * 在途（1/2）且本地持有真实实例号：按实例 id 查询 BPM，运行中→APPROVING，终态→映射，查无→UNKNOWN。
     */
    private ProcurementReconcileRespVO.Item reconcileInFlight(ProcurementApplicationDO application,
                                                              String processInstanceId, boolean dryRun,
                                                              Long operatorUserId) {
        Integer from = application.getBusinessStatus();
        if (processInstanceId == null || processInstanceId.isBlank()) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "在途但缺少流程实例编号，无法对账");
        }
        BpmLookup lookup = lookupById(processInstanceId);
        if (lookup.error) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN, "BPM 查询失败");
        }
        BpmProcessInstanceQueryRespDTO bpm = lookup.single;
        if (bpm == null) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "BPM 查无该流程实例，不写库");
        }
        if (!metadataMatches(bpm, application)) {
            return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_AMBIGUOUS,
                    "BPM 实例元数据与本地不匹配（租户/流程定义/业务键）");
        }
        ProcurementBusinessStatusEnum target = toTargetStatus(bpm.getStatus());
        if (target == null) {
            return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "未知 BPM 状态: " + bpm.getStatus());
        }
        if (target == ProcurementBusinessStatusEnum.APPROVING) {
            if (ProcurementBusinessStatusEnum.APPROVING.getStatus().equals(from)) {
                return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_UNCHANGED, "本地已为审批中");
            }
            if (dryRun) {
                return item(application, bpm, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                        "[dryRun] 将推进为审批中");
            }
            Boolean updated = transactionTemplate.execute(status -> {
                boolean repaired = applicationDbAccess.markApproving(application.getId(), processInstanceId);
                if (repaired) {
                    audit(application, from, target.getStatus(), processInstanceId, bpm,
                            "BPM 运行中：SUBMITTED→APPROVING", operatorUserId);
                }
                return repaired;
            });
            if (Boolean.TRUE.equals(updated)) {
                return item(application, bpm, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                        "已推进为审批中");
            }
            return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                    "条件更新未命中（并发已处理或实例不匹配）");
        }
        // 终态
        if (dryRun) {
            return item(application, bpm, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                    "[dryRun] 将按 BPM 终态修复为 " + target.getDesc());
        }
        Boolean updated = transactionTemplate.execute(status -> {
            boolean repaired = applicationDbAccess.updateStatusByProcessInstance(application.getId(),
                    processInstanceId, target.getStatus(), null);
            if (repaired) {
                audit(application, from, target.getStatus(), processInstanceId, bpm,
                        "按 BPM 终态修复为 " + target.getDesc(), operatorUserId);
            }
            return repaired;
        });
        if (Boolean.TRUE.equals(updated)) {
            return item(application, bpm, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                    "已按 BPM 终态修复为 " + target.getDesc());
        }
        return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                "条件更新未命中（并发已处理或实例不匹配）");
    }

    /**
     * 本地实例号为占位（SUBMITTING）：按 businessKey 找到唯一/唯一的在途实例后回填并同步。
     */
    private ProcurementReconcileRespVO.Item reconcilePlaceholder(ProcurementApplicationDO application, boolean dryRun,
                                                                 Long operatorUserId) {
        Integer from = application.getBusinessStatus();
        BpmLookup lookup = lookupByBusinessKey(application);
        if (lookup.error) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN, "BPM 查询失败");
        }
        List<BpmProcessInstanceQueryRespDTO> valid = validInstances(lookup.list, application);
        if (valid.isEmpty()) {
            if (lookup.list != null && !lookup.list.isEmpty()) {
                return item(application, null, null, ProcurementReconcileRespVO.RESULT_AMBIGUOUS,
                        "BPM 返回的实例租户/流程定义/业务键与本地不匹配");
            }
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "占位实例未在 BPM 找到对应实例，不回退草稿");
        }
        BpmProcessInstanceQueryRespDTO current = pickCurrent(valid);
        if (current == null) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_AMBIGUOUS,
                    "存在多个 BPM 实例且无法确定当前实例");
        }
        ProcurementBusinessStatusEnum target = toTargetStatus(current.getStatus());
        if (target == null) {
            return item(application, current, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "未知 BPM 状态: " + current.getStatus());
        }
        if (dryRun) {
            return item(application, current, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                    "[dryRun] 将回填实例号(" + current.getId() + ")并同步为 " + target.getDesc());
        }
        Boolean updated = transactionTemplate.execute(status -> {
            boolean repaired = applicationDbAccess.fillPlaceholderProcessInstance(application.getId(),
                    ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER, current.getId(), target.getStatus());
            if (repaired) {
                audit(application, from, target.getStatus(), application.getProcessInstanceId(), current,
                        "占位回填实例号并同步为 " + target.getDesc(), operatorUserId);
            }
            return repaired;
        });
        if (Boolean.TRUE.equals(updated)) {
            return item(application, current, target.getStatus(), ProcurementReconcileRespVO.RESULT_REPAIRED,
                    "已回填实例号并同步为 " + target.getDesc());
        }
        return item(application, current, null, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                "条件更新未命中（并发已处理）");
    }

    /**
     * 本地为草稿/驳回/已取消：按 businessKey 查全部实例，存在在途/已通过→孤儿报告；否则核对终态。
     */
    private ProcurementReconcileRespVO.Item reconcileNotInFlight(ProcurementApplicationDO application, boolean dryRun,
                                                                 Long operatorUserId) {
        Integer from = application.getBusinessStatus();
        BpmLookup lookup = lookupByBusinessKey(application);
        if (lookup.error) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN, "BPM 查询失败");
        }
        List<BpmProcessInstanceQueryRespDTO> valid = validInstances(lookup.list, application);
        if (valid.isEmpty() && lookup.list != null && !lookup.list.isEmpty()) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_AMBIGUOUS,
                    "BPM 返回的实例租户/流程定义/业务键与本地不匹配");
        }
        BpmProcessInstanceQueryRespDTO active = firstActive(valid);
        if (active != null) {
            return item(application, active, from, ProcurementReconcileRespVO.RESULT_ORPHAN_BPM_INSTANCE,
                    "本地为 " + statusDesc(from) + " 但 BPM 存在在途/已通过实例，仅报告不挂接不取消");
        }
        if (valid.isEmpty()) {
            if (from == ProcurementBusinessStatusEnum.DRAFT.getStatus()) {
                return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNCHANGED, "草稿无对应 BPM 实例");
            }
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN, "BPM 查无对应实例");
        }
        if (from == ProcurementBusinessStatusEnum.DRAFT.getStatus()) {
            return item(application, latest(valid), from, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                    "草稿存在历史终态 BPM 实例，仅报告不处理");
        }
        ProcurementBusinessStatusEnum expected = expectedLocalStatus(valid);
        if (expected != null && expected.getStatus().equals(from)) {
            return item(application, latest(valid), from, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                    "本地终态与 BPM 一致");
        }
        return item(application, latest(valid), from, ProcurementReconcileRespVO.RESULT_CONFLICT,
                "本地终态与 BPM 终态不一致，不写库");
    }

    /**
     * 本地已审批类终态（3/6/7）：BPM 应为 APPROVE；不一致/查无分别报告 CONFLICT/UNKNOWN。
     */
    private ProcurementReconcileRespVO.Item reconcileApprovedTerminal(ProcurementApplicationDO application,
                                                                      String processInstanceId) {
        Integer from = application.getBusinessStatus();
        if (processInstanceId == null || processInstanceId.isBlank()) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "本地终态但缺少流程实例编号");
        }
        BpmLookup lookup = lookupById(processInstanceId);
        if (lookup.error) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN, "BPM 查询失败");
        }
        BpmProcessInstanceQueryRespDTO bpm = lookup.single;
        if (bpm == null) {
            return item(application, null, null, ProcurementReconcileRespVO.RESULT_UNKNOWN,
                    "BPM 查无该流程实例，不写库");
        }
        if (!metadataMatches(bpm, application)) {
            return item(application, bpm, null, ProcurementReconcileRespVO.RESULT_AMBIGUOUS,
                    "BPM 实例元数据与本地不匹配（租户/流程定义/业务键）");
        }
        if (BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(bpm.getStatus())) {
            return item(application, bpm, from, ProcurementReconcileRespVO.RESULT_UNCHANGED,
                    "本地已审批类终态且 BPM 审批通过");
        }
        return item(application, bpm, from, ProcurementReconcileRespVO.RESULT_CONFLICT,
                "本地已审批类终态与 BPM 状态不一致，不写库");
    }

    // ==================== BPM 查询与校验 ====================

    private BpmLookup lookupById(String processInstanceId) {
        try {
            CommonResult<BpmProcessInstanceQueryRespDTO> result =
                    bpmProcessInstanceApi.getProcessInstance(processInstanceId);
            if (result == null || result.isError()) {
                return BpmLookup.error();
            }
            return BpmLookup.single(result.getData());
        } catch (Exception ex) {
            log.warn("[lookupById][查询流程实例({}) 异常]", processInstanceId, ex);
            return BpmLookup.error();
        }
    }

    private BpmLookup lookupByBusinessKey(ProcurementApplicationDO application) {
        if (application.getApplicationNo() == null) {
            return BpmLookup.emptyList();
        }
        try {
            CommonResult<List<BpmProcessInstanceQueryRespDTO>> result = bpmProcessInstanceApi
                    .getProcessInstanceListByBusinessKey(ProcurementProcessConstants.PROCESS_KEY,
                            application.getApplicationNo());
            if (result == null || result.isError()) {
                return BpmLookup.error();
            }
            return BpmLookup.list(result.getData());
        } catch (Exception ex) {
            log.warn("[lookupByBusinessKey][申请({}) 查询流程实例异常]", application.getApplicationNo(), ex);
            return BpmLookup.error();
        }
    }

    /**
     * 核验租户归属、流程定义键、业务键（实例代次由调用方的 id/唯一在途实例确定）。
     */
    private boolean metadataMatches(BpmProcessInstanceQueryRespDTO bpm, ProcurementApplicationDO application) {
        if (bpm == null || bpm.getId() == null) {
            return false;
        }
        if (!ProcurementProcessConstants.PROCESS_KEY.equals(bpm.getProcessDefinitionKey())) {
            return false;
        }
        if (application.getApplicationNo() == null
                || !application.getApplicationNo().equals(bpm.getBusinessKey())) {
            return false;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId != null && bpm.getTenantId() != null
                && !String.valueOf(tenantId).equals(bpm.getTenantId())) {
            return false;
        }
        return true;
    }

    private List<BpmProcessInstanceQueryRespDTO> validInstances(List<BpmProcessInstanceQueryRespDTO> instances,
                                                                ProcurementApplicationDO application) {
        List<BpmProcessInstanceQueryRespDTO> valid = new ArrayList<>();
        if (instances == null) {
            return valid;
        }
        for (BpmProcessInstanceQueryRespDTO instance : instances) {
            if (metadataMatches(instance, application)) {
                valid.add(instance);
            }
        }
        return valid;
    }

    /**
     * 选出「当前实例」：只有一个实例就是它；多个实例时仅当恰有一个在途（RUNNING/NOT_START）实例才可确定，
     * 否则返回 null 由调用方报告 AMBIGUOUS。
     */
    private static BpmProcessInstanceQueryRespDTO pickCurrent(List<BpmProcessInstanceQueryRespDTO> valid) {
        if (valid.isEmpty()) {
            return null;
        }
        if (valid.size() == 1) {
            return valid.get(0);
        }
        BpmProcessInstanceQueryRespDTO active = null;
        int activeCount = 0;
        for (BpmProcessInstanceQueryRespDTO instance : valid) {
            if (isActiveStatus(instance.getStatus())) {
                active = instance;
                activeCount++;
            }
        }
        return activeCount == 1 ? active : null;
    }

    /**
     * 本地非在途时，BPM 存在「运行中 / 未开始 / 已通过」实例都视为孤儿（仅报告，不挂接不取消）。
     */
    private static BpmProcessInstanceQueryRespDTO firstActive(List<BpmProcessInstanceQueryRespDTO> valid) {
        for (BpmProcessInstanceQueryRespDTO instance : valid) {
            if (isActiveStatus(instance.getStatus())
                    || BpmProcessInstanceStatusEnum.APPROVE.getStatus().equals(instance.getStatus())) {
                return instance;
            }
        }
        return null;
    }

    private static BpmProcessInstanceQueryRespDTO latest(List<BpmProcessInstanceQueryRespDTO> valid) {
        // 列表由 BPM 侧按开始时间倒序返回，这里取第一个（无开始时间字段，保持接口顺序）
        return valid.isEmpty() ? null : valid.get(0);
    }

    private static boolean isActiveStatus(Integer bpmStatus) {
        return BpmProcessInstanceStatusEnum.RUNNING.getStatus().equals(bpmStatus)
                || BpmProcessInstanceStatusEnum.NOT_START.getStatus().equals(bpmStatus);
    }

    /**
     * BPM 状态 → 采购业务状态；NOT_START/RUNNING 视为在途（APPROVING），终态复用唯一映射函数。
     */
    private static ProcurementBusinessStatusEnum toTargetStatus(Integer bpmStatus) {
        if (bpmStatus == null) {
            return null;
        }
        if (isActiveStatus(bpmStatus)) {
            return ProcurementBusinessStatusEnum.APPROVING;
        }
        return ProcurementBpmGateway.mapStatus(bpmStatus);
    }

    /**
     * 终态实例集合中对应本地业务状态：APPROVE→APPROVED、REJECT→REJECTED、CANCEL→CANCELLED。
     */
    private static ProcurementBusinessStatusEnum expectedLocalStatus(List<BpmProcessInstanceQueryRespDTO> instances) {
        for (BpmProcessInstanceQueryRespDTO instance : instances) {
            ProcurementBusinessStatusEnum mapped = ProcurementBpmGateway.mapStatus(instance.getStatus());
            if (mapped != null) {
                return mapped;
            }
        }
        return null;
    }

    private static String statusDesc(Integer status) {
        ProcurementBusinessStatusEnum businessStatus = ProcurementBusinessStatusEnum.valueOf(status);
        return businessStatus != null ? businessStatus.getDesc() : String.valueOf(status);
    }

    // ==================== 审计与组装 ====================

    private void audit(ProcurementApplicationDO application, Integer fromStatus, Integer toStatus,
                       String oldProcessInstanceId, BpmProcessInstanceQueryRespDTO bpm, String message,
                       Long operatorUserId) {
        try {
            ProcurementReconcileAuditDO audit = ProcurementReconcileAuditDO.builder()
                    .applicationId(application.getId())
                    .applicationNo(application.getApplicationNo())
                    .fromStatus(fromStatus)
                    .toStatus(toStatus)
                    // 审计表列 NOT NULL DEFAULT ''，旧实例号为空时落空串（唯一键含该列，空串同样可去重）
                    .processInstanceId(oldProcessInstanceId == null ? "" : oldProcessInstanceId)
                    .bpmProcessInstanceId(bpm == null ? null : bpm.getId())
                    .bpmStatus(bpm == null ? null : bpm.getStatus())
                    .result(ProcurementReconcileRespVO.RESULT_REPAIRED)
                    .message(message)
                    .build();
            reconcileAuditMapper.insert(audit);
        } catch (DuplicateKeyException ex) {
            // 唯一键 (application_id, from_status, to_status, process_instance_id) 兜底并发重复修复
            log.info("[audit][申请({}) 重复修复审计命中唯一键，忽略；操作人({})]",
                    application.getId(), operatorUserId);
        }
    }

    private ProcurementReconcileRespVO.Item item(ProcurementApplicationDO application,
                                                 BpmProcessInstanceQueryRespDTO bpm, Integer toStatus,
                                                 String result, String message) {
        ProcurementReconcileRespVO.Item item = new ProcurementReconcileRespVO.Item();
        item.setId(application.getId());
        item.setApplicationNo(application.getApplicationNo());
        item.setFromStatus(application.getBusinessStatus());
        item.setToStatus(toStatus != null ? toStatus : application.getBusinessStatus());
        item.setProcessInstanceId(application.getProcessInstanceId());
        if (bpm != null) {
            item.setBpmProcessInstanceId(bpm.getId());
            item.setBpmStatus(bpm.getStatus());
        }
        item.setResult(result);
        item.setMessage(message);
        return item;
    }

    /**
     * BPM 查询结果：区分「查询失败」「单个实例」「列表」。
     */
    private static final class BpmLookup {

        private final boolean error;
        private final BpmProcessInstanceQueryRespDTO single;
        private final List<BpmProcessInstanceQueryRespDTO> list;

        private BpmLookup(boolean error, BpmProcessInstanceQueryRespDTO single,
                          List<BpmProcessInstanceQueryRespDTO> list) {
            this.error = error;
            this.single = single;
            this.list = list;
        }

        static BpmLookup error() {
            return new BpmLookup(true, null, null);
        }

        static BpmLookup single(BpmProcessInstanceQueryRespDTO single) {
            return new BpmLookup(false, single, single == null ? List.of() : List.of(single));
        }

        static BpmLookup list(List<BpmProcessInstanceQueryRespDTO> list) {
            return new BpmLookup(false, null, list == null ? List.of() : list);
        }

        static BpmLookup emptyList() {
            return new BpmLookup(false, null, List.of());
        }

    }

}
