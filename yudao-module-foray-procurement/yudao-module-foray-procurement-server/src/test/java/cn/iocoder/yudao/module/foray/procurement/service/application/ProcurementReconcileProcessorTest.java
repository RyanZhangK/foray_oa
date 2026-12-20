package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceQueryRespDTO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementReconcileAuditDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementReconcileAuditMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * OA-06 对账处理器单测：映射复用、幂等、歧义/未知/孤儿/冲突不写库、dryRun、审计去重。
 */
@ExtendWith(MockitoExtension.class)
class ProcurementReconcileProcessorTest {

    private static final Long APPLICATION_ID = 1000L;
    private static final Long OPERATOR_ID = 900L;
    private static final String APPLICATION_NO = "2027-BZJ-1001";
    private static final String PROCESS_INSTANCE_ID = "pi-1";
    private static final String PROCESS_KEY = ProcurementProcessConstants.PROCESS_KEY;
    private static final String PLACEHOLDER = ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER;
    private static final Long TENANT_ID = 1L;

    @Mock
    private ProcurementApplicationMapper applicationMapper;
    @Mock
    private ProcurementApplicationDbAccess applicationDbAccess;
    @Mock
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Mock
    private ProcurementReconcileAuditMapper reconcileAuditMapper;

    @InjectMocks
    private ProcurementReconcileProcessor processor;

    private RecordingTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
        transactionManager = new RecordingTransactionManager();
        ReflectionTestUtils.setField(processor, "transactionTemplate", new TransactionTemplate(transactionManager));
    }

    /**
     * 可观测的事务管理器：只记录 begin/commit/rollback 次数，不连库。
     */
    private static final class RecordingTransactionManager implements PlatformTransactionManager {
        private int begun;
        private int commits;
        private int rollbacks;

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            begun++;
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            commits++;
        }

        @Override
        public void rollback(TransactionStatus status) {
            rollbacks++;
        }
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ========== 在途（持有真实实例号） ==========

    @Test
    void in_flight_running_repairs_submitted_to_approving() {
        ProcurementApplicationDO application = application(ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                PROCESS_INSTANCE_ID);
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application);
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getChecked());
        assertEquals(1, resp.getRepaired());
        ProcurementReconcileRespVO.Item item = resp.getItems().get(0);
        assertEquals(ProcurementReconcileRespVO.RESULT_REPAIRED, item.getResult());
        assertEquals(ProcurementBusinessStatusEnum.APPROVING.getStatus(), item.getToStatus());
        assertEquals("pi-1", item.getBpmProcessInstanceId());
        verify(applicationDbAccess).markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID);
        verify(reconcileAuditMapper).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void in_flight_approved_repairs_terminal_by_process_instance() {
        ProcurementApplicationDO application = application(ProcurementBusinessStatusEnum.APPROVING.getStatus(),
                PROCESS_INSTANCE_ID);
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application);
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.APPROVE.getStatus())));
        when(applicationDbAccess.updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), null)).thenReturn(true);

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getRepaired());
        assertEquals(ProcurementBusinessStatusEnum.APPROVED.getStatus(), resp.getItems().get(0).getToStatus());
        verify(applicationDbAccess).updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), null);
        verify(reconcileAuditMapper).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void in_flight_missing_in_bpm_is_unknown_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(null));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnknown());
        assertEquals(0, resp.getRepaired());
        assertEquals(ProcurementReconcileRespVO.RESULT_UNKNOWN, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void in_flight_query_error_is_unknown_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.error(500, "bpm unavailable"));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnknown());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void in_flight_metadata_mismatch_is_ambiguous_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        BpmProcessInstanceQueryRespDTO wrongTenant = bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus());
        wrongTenant.setTenantId("2");
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(wrongTenant));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        // 租户不匹配（Flowable 实例属于其他租户）：只报告 AMBIGUOUS，不写库
        assertEquals(1, resp.getConflicts());
        assertEquals(ProcurementReconcileRespVO.RESULT_AMBIGUOUS, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void in_flight_definition_key_mismatch_is_ambiguous_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        BpmProcessInstanceQueryRespDTO wrongDef = bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus());
        wrongDef.setProcessDefinitionKey("another_process");
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(wrongDef));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(ProcurementReconcileRespVO.RESULT_AMBIGUOUS, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    // ========== 占位 ==========

    @Test
    void placeholder_running_fills_instance_and_syncs_to_approving() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-9", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));
        when(applicationDbAccess.fillPlaceholderProcessInstance(APPLICATION_ID, PLACEHOLDER, "pi-9",
                ProcurementBusinessStatusEnum.APPROVING.getStatus())).thenReturn(true);

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getRepaired());
        ProcurementReconcileRespVO.Item item = resp.getItems().get(0);
        assertEquals(ProcurementReconcileRespVO.RESULT_REPAIRED, item.getResult());
        assertEquals("pi-9", item.getBpmProcessInstanceId());
        assertEquals(ProcurementBusinessStatusEnum.APPROVING.getStatus(), item.getToStatus());
        verify(applicationDbAccess).fillPlaceholderProcessInstance(APPLICATION_ID, PLACEHOLDER, "pi-9",
                ProcurementBusinessStatusEnum.APPROVING.getStatus());
        verify(reconcileAuditMapper).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void placeholder_without_bpm_instance_is_unknown_and_no_rollback_to_draft() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of()));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnknown());
        assertEquals(ProcurementReconcileRespVO.RESULT_UNKNOWN, resp.getItems().get(0).getResult());
        // 不得回退草稿、不得清理占位
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void placeholder_with_two_running_instances_is_ambiguous_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-8", BpmProcessInstanceStatusEnum.RUNNING.getStatus()),
                        bpm("pi-9", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(ProcurementReconcileRespVO.RESULT_AMBIGUOUS, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void placeholder_with_one_history_instance_is_deterministic() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-8", BpmProcessInstanceStatusEnum.REJECT.getStatus()))));
        when(applicationDbAccess.fillPlaceholderProcessInstance(eq(APPLICATION_ID), eq(PLACEHOLDER), eq("pi-8"),
                eq(ProcurementBusinessStatusEnum.REJECTED.getStatus()))).thenReturn(true);

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getRepaired());
        assertEquals(ProcurementBusinessStatusEnum.REJECTED.getStatus(), resp.getItems().get(0).getToStatus());
    }

    // ========== 非在途（草稿/驳回/取消）+ 已审批类终态 ==========

    @Test
    void draft_with_running_bpm_is_orphan_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.DRAFT.getStatus(), null));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getConflicts());
        assertEquals(ProcurementReconcileRespVO.RESULT_ORPHAN_BPM_INSTANCE, resp.getItems().get(0).getResult());
        // 不挂接、不取消
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void rejected_with_approved_bpm_is_orphan() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-2", BpmProcessInstanceStatusEnum.APPROVE.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(ProcurementReconcileRespVO.RESULT_ORPHAN_BPM_INSTANCE, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void rejected_with_cancelled_bpm_is_conflict() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-2", BpmProcessInstanceStatusEnum.CANCEL.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getConflicts());
        assertEquals(ProcurementReconcileRespVO.RESULT_CONFLICT, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void rejected_terminal_matching_bpm_is_unchanged() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-2", BpmProcessInstanceStatusEnum.REJECT.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnchanged());
        assertEquals(ProcurementReconcileRespVO.RESULT_UNCHANGED, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void approved_local_with_rejected_bpm_is_conflict_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.REJECT.getStatus())));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getConflicts());
        assertEquals(ProcurementReconcileRespVO.RESULT_CONFLICT, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void approved_local_with_missing_bpm_is_unknown_and_not_written() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.PURCHASED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(null));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnknown());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    // ========== dryRun / 幂等 / 审计去重 / 扫描有界 ==========

    @Test
    void dry_run_reports_repair_without_writing() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, true), OPERATOR_ID);

        assertEquals(1, resp.getRepaired());
        assertEquals(ProcurementReconcileRespVO.RESULT_REPAIRED, resp.getItems().get(0).getResult());
        assertEquals(ProcurementBusinessStatusEnum.APPROVING.getStatus(), resp.getItems().get(0).getToStatus());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
    }

    @Test
    void second_run_conditional_update_miss_is_unchanged_and_audit_is_not_duplicated() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        // 第一次修复已把本地推进为 APPROVING；再次以旧快照对账时条件更新不命中
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(false);

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(0, resp.getRepaired());
        assertEquals(1, resp.getUnchanged());
        assertEquals(ProcurementReconcileRespVO.RESULT_UNCHANGED, resp.getItems().get(0).getResult());
        verify(reconcileAuditMapper, never()).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void already_approving_with_running_bpm_is_unchanged() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnchanged());
        verify(applicationDbAccess, never()).markApproving(anyLong(), anyString());
        verify(reconcileAuditMapper, never()).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void duplicate_repair_audit_key_is_ignored() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);
        when(reconcileAuditMapper.insert(any(ProcurementReconcileAuditDO.class))).thenThrow(new DuplicateKeyException("duplicate audit"));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        // 审计唯一键兜底并发重复修复，不因审计冲突回滚/报错
        assertEquals(1, resp.getRepaired());
        verify(reconcileAuditMapper).insert(any(ProcurementReconcileAuditDO.class));
    }

    @Test
    void scan_without_id_is_bounded_and_reports_remaining() {
        when(applicationMapper.selectReconcileCandidateCount()).thenReturn(205L);
        when(applicationMapper.selectReconcileCandidates(ProcurementReconcileProcessor.MAX_SCAN))
                .thenReturn(List.of(application(ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                        PROCESS_INSTANCE_ID)));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);

        ProcurementReconcileRespVO resp = processor.reconcile(new ProcurementReconcileReqVO(), OPERATOR_ID);

        assertEquals(1, resp.getChecked());
        assertEquals(1, resp.getRepaired());
        assertEquals(204, resp.getRemaining());
        verify(applicationMapper).selectReconcileCandidates(ProcurementReconcileProcessor.MAX_SCAN);
    }

    @Test
    void reconcile_by_missing_id_throws() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID));

        assertEquals(ErrorCodeConstants.APPLICATION_NOT_EXISTS.getCode(), ex.getCode());
    }

    @Test
    void multiple_runs_do_not_start_new_process_or_change_amount() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        // 第一次：修复；第二次（条件更新不命中）：不变
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID))
                .thenReturn(true, false);

        ProcurementReconcileRespVO first = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);
        ProcurementReconcileRespVO second = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, first.getRepaired());
        assertEquals(0, second.getRepaired());
        assertEquals(1, second.getUnchanged());
        // 对账不调用 BPM 审批/启动接口，仅查询；重复执行无新增修复
        verify(bpmProcessInstanceApi, times(2)).getProcessInstance(PROCESS_INSTANCE_ID);
        verify(bpmProcessInstanceApi, never()).createProcessInstance(anyLong(), any());
        verify(reconcileAuditMapper, times(1)).insert(any(ProcurementReconcileAuditDO.class));
    }

    // ========== R3：修复 + 审计同事务 / 逐条异常隔离 ==========

    @Test
    void audit_failure_rolls_back_repair_and_reports_unknown() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);
        when(reconcileAuditMapper.insert(any(ProcurementReconcileAuditDO.class)))
                .thenThrow(new DataAccessResourceFailureException("audit db down"));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        // 审计写入失败（非重复键）→ 修复条件更新与审计在同一事务内回滚，报告 UNKNOWN 不假装已修复
        assertEquals(1, transactionManager.begun);
        assertEquals(1, transactionManager.rollbacks);
        assertEquals(0, transactionManager.commits);
        assertEquals(0, resp.getRepaired());
        assertEquals(1, resp.getUnknown());
        ProcurementReconcileRespVO.Item item = resp.getItems().get(0);
        assertEquals(ProcurementReconcileRespVO.RESULT_UNKNOWN, item.getResult());
        assertEquals(ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), item.getToStatus());
        assertNull(item.getBpmProcessInstanceId());
        verify(applicationDbAccess).markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID);
    }

    @Test
    void placeholder_audit_failure_rolls_back_fill_and_reports_unknown() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-9", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));
        when(applicationDbAccess.fillPlaceholderProcessInstance(APPLICATION_ID, PLACEHOLDER, "pi-9",
                ProcurementBusinessStatusEnum.APPROVING.getStatus())).thenReturn(true);
        when(reconcileAuditMapper.insert(any(ProcurementReconcileAuditDO.class)))
                .thenThrow(new DataAccessResourceFailureException("audit db down"));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(0, resp.getRepaired());
        assertEquals(1, resp.getUnknown());
        assertEquals(0, resp.getUnchanged());
        assertEquals(1, transactionManager.begun);
        assertEquals(1, transactionManager.rollbacks);
        assertEquals(0, transactionManager.commits);
        assertEquals(ProcurementReconcileRespVO.RESULT_UNKNOWN, resp.getItems().get(0).getResult());
        verify(applicationDbAccess).fillPlaceholderProcessInstance(APPLICATION_ID, PLACEHOLDER, "pi-9",
                ProcurementBusinessStatusEnum.APPROVING.getStatus());
    }

    @Test
    void batch_isolates_one_failed_audit_and_continues_with_other_candidates() {
        Long secondId = 1001L;
        ProcurementApplicationDO first = application(ProcurementBusinessStatusEnum.SUBMITTED.getStatus(),
                PROCESS_INSTANCE_ID);
        ProcurementApplicationDO second = ProcurementApplicationDO.builder()
                .id(secondId).applicationNo("2027-BZJ-1002").businessStatus(
                        ProcurementBusinessStatusEnum.SUBMITTED.getStatus())
                .processInstanceId("pi-2").build();
        when(applicationMapper.selectReconcileCandidateCount()).thenReturn(2L);
        when(applicationMapper.selectReconcileCandidates(ProcurementReconcileProcessor.MAX_SCAN))
                .thenReturn(List.of(first, second));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        BpmProcessInstanceQueryRespDTO secondBpm = bpm("pi-2", BpmProcessInstanceStatusEnum.RUNNING.getStatus());
        secondBpm.setBusinessKey("2027-BZJ-1002");
        when(bpmProcessInstanceApi.getProcessInstance("pi-2"))
                .thenReturn(CommonResult.success(secondBpm));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);
        when(applicationDbAccess.markApproving(secondId, "pi-2")).thenReturn(true);
        when(reconcileAuditMapper.insert(any(ProcurementReconcileAuditDO.class))).thenAnswer(invocation -> {
            ProcurementReconcileAuditDO audit = invocation.getArgument(0);
            if (APPLICATION_ID.equals(audit.getApplicationId())) {
                throw new DataAccessResourceFailureException("audit db down");
            }
            return 1;
        });

        ProcurementReconcileRespVO resp = processor.reconcile(new ProcurementReconcileReqVO(), OPERATOR_ID);

        // 第一条审计失败只回滚第一条；批循环继续处理第二条并成功提交
        assertEquals(2, resp.getChecked());
        assertEquals(1, resp.getRepaired());
        assertEquals(1, resp.getUnknown());
        assertEquals(0, resp.getConflicts());
        assertEquals(2, transactionManager.begun);
        assertEquals(1, transactionManager.rollbacks);
        assertEquals(1, transactionManager.commits);
        assertEquals(ProcurementReconcileRespVO.RESULT_UNKNOWN, resp.getItems().get(0).getResult());
        assertEquals(ProcurementReconcileRespVO.RESULT_REPAIRED, resp.getItems().get(1).getResult());
    }

    @Test
    void audit_duplicate_key_still_commits_repair() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID));
        when(bpmProcessInstanceApi.getProcessInstance(PROCESS_INSTANCE_ID))
                .thenReturn(CommonResult.success(bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus())));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);
        when(reconcileAuditMapper.insert(any(ProcurementReconcileAuditDO.class)))
                .thenThrow(new DuplicateKeyException("duplicate audit"));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getRepaired());
        assertEquals(1, transactionManager.begun);
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
    }

    // ========== R4：占位 + 非在途状态按非在途报告，不误报 REPAIRED ==========

    @Test
    void placeholder_with_draft_status_is_orphan_not_filled() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.DRAFT.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getConflicts());
        assertEquals(ProcurementReconcileRespVO.RESULT_ORPHAN_BPM_INSTANCE, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
        assertEquals(0, transactionManager.begun);
    }

    @Test
    void placeholder_with_cancelled_status_and_dry_run_is_not_reported_repaired() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-1", BpmProcessInstanceStatusEnum.RUNNING.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, true), OPERATOR_ID);

        assertEquals(0, resp.getRepaired());
        assertEquals(1, resp.getConflicts());
        ProcurementReconcileRespVO.Item item = resp.getItems().get(0);
        assertEquals(ProcurementReconcileRespVO.RESULT_ORPHAN_BPM_INSTANCE, item.getResult());
        assertEquals(ProcurementBusinessStatusEnum.CANCELLED.getStatus(), item.getToStatus());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
        assertEquals(0, transactionManager.begun);
    }

    @Test
    void placeholder_with_rejected_status_and_rejected_bpm_is_unchanged() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PLACEHOLDER));
        when(bpmProcessInstanceApi.getProcessInstanceListByBusinessKey(PROCESS_KEY, APPLICATION_NO))
                .thenReturn(CommonResult.success(List.of(
                        bpm("pi-1", BpmProcessInstanceStatusEnum.REJECT.getStatus()))));

        ProcurementReconcileRespVO resp = processor.reconcile(request(APPLICATION_ID, false), OPERATOR_ID);

        assertEquals(1, resp.getUnchanged());
        assertEquals(ProcurementReconcileRespVO.RESULT_UNCHANGED, resp.getItems().get(0).getResult());
        verifyNoInteractions(applicationDbAccess, reconcileAuditMapper);
        assertEquals(0, transactionManager.begun);
    }

    // ========== 辅助 ==========

    private static ProcurementReconcileReqVO request(Long id, boolean dryRun) {
        ProcurementReconcileReqVO reqVO = new ProcurementReconcileReqVO();
        reqVO.setId(id);
        reqVO.setDryRun(dryRun);
        return reqVO;
    }

    private static ProcurementApplicationDO application(Integer businessStatus, String processInstanceId) {
        return ProcurementApplicationDO.builder()
                .id(APPLICATION_ID)
                .applicationNo(APPLICATION_NO)
                .businessStatus(businessStatus)
                .processInstanceId(processInstanceId)
                .build();
    }

    private static BpmProcessInstanceQueryRespDTO bpm(String id, Integer status) {
        BpmProcessInstanceQueryRespDTO dto = new BpmProcessInstanceQueryRespDTO();
        dto.setId(id);
        dto.setProcessDefinitionKey(PROCESS_KEY);
        dto.setBusinessKey(APPLICATION_NO);
        dto.setTenantId(String.valueOf(TENANT_ID));
        dto.setStatus(status);
        return dto;
    }

}
