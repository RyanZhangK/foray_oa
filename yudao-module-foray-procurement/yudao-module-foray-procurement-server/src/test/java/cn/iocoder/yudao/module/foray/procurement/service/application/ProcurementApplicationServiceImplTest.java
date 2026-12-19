package cn.iocoder.yudao.module.foray.procurement.service.application;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bpm.api.task.BpmProcessInstanceApi;
import cn.iocoder.yudao.module.bpm.api.task.dto.BpmProcessInstanceCreateReqDTO;
import cn.iocoder.yudao.module.bpm.enums.task.BpmProcessInstanceStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationStatisticsRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.util.ProcurementDataScope;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementInvoiceMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementBusinessStatusEnum;
import cn.iocoder.yudao.module.foray.procurement.enums.ProcurementProcessConstants;
import cn.iocoder.yudao.module.foray.procurement.service.code.ProcurementCodeService;
import cn.iocoder.yudao.module.foray.procurement.service.item.ProcurementItemService;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcurementApplicationServiceImpl} 单元测试。
 *
 * 重点覆盖审查清单里的四条红线：
 * <ol>
 *     <li>金额篡改：总额只能由明细服务端汇总，提交前重算；</li>
 *     <li>重复提交：条件占位失败即拒绝，绝不会向 BPM 发起第二个流程；</li>
 *     <li>回调重放：条件更新返回 0 行时如实返回 false，不覆盖终结状态；</li>
 *     <li>越权：非申请人不能修改 / 提交 / 取消他人单据；前端传入的 startUserId 会被忽略。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProcurementApplicationServiceImplTest {

    private static final Long LOGIN_USER_ID = 100L;
    private static final Long OTHER_USER_ID = 200L;
    private static final Long DEPT_ID = 30L;
    private static final Long LEADER_ID = 40L;
    private static final Long APPLICATION_ID = 1000L;
    private static final String APPLICATION_NO = "2027-BZJ-0001";
    private static final String PROCESS_INSTANCE_ID = "900001";
    private static final String PLACEHOLDER = ProcurementBpmGateway.PROCESS_INSTANCE_PLACEHOLDER;

    @Mock
    private ProcurementApplicationMapper applicationMapper;
    @Mock
    private ProcurementInvoiceMapper invoiceMapper;
    @Mock
    private ProcurementItemService itemService;
    @Mock
    private ProcurementCodeService codeService;
    @Mock
    private ProcurementBpmGateway bpmGateway;
    @Mock
    private ProcurementApplicationDbAccess applicationDbAccess;
    @Mock
    private BpmProcessInstanceApi bpmProcessInstanceApi;
    @Mock
    private AdminUserApi adminUserApi;
    @Mock
    private ProcurementDataScopeResolver dataScopeResolver;
    @Mock
    private ProcurementReconcileProcessor reconcileProcessor;

    @InjectMocks
    private ProcurementApplicationServiceImpl applicationService;

    @BeforeEach
    void setUp() {
        // 默认：取号返回固定编号
        when(codeService.generateApplicationNo(anyString(), anyString())).thenReturn(APPLICATION_NO);
    }

    // ========== 草稿维护 ==========

    @Test
    void create_application_ignores_client_amount_and_sums_items() {
        ProcurementApplicationSaveVO saveVO = newProcurementSaveVO();

        Long id = applicationService.createApplication(LOGIN_USER_ID, DEPT_ID, saveVO);

        // 主表先落 0 元草稿，插入后才能带 id 写明细
        ArgumentCaptor<ProcurementApplicationDO> insertCaptor = ArgumentCaptor.forClass(ProcurementApplicationDO.class);
        verify(applicationMapper).insert(insertCaptor.capture());
        ProcurementApplicationDO inserted = insertCaptor.getValue();
        assertNull(inserted.getId());
        assertEquals(APPLICATION_NO, inserted.getApplicationNo());
        assertEquals(ProcurementBusinessStatusEnum.DRAFT.getStatus(), inserted.getBusinessStatus());
        assertEquals(0, BigDecimal.ZERO.setScale(2).compareTo(inserted.getTotalAmount()));
        assertNull(inserted.getProcessInstanceId(), "新建草稿不能带流程实例号");
        assertEquals(LOGIN_USER_ID, inserted.getStartUserId());

        // 总额只来自 ProcurementItemService.replaceItems（服务端按 quantity × unitPrice 汇总）
        verify(itemService).replaceItems(isNull(), eq(saveVO.getItems()));
        verify(applicationMapper).updateById(any(ProcurementApplicationDO.class));
        assertEquals(null, id, "insert 未回填 id 时返回 null（真实环境由 MyBatis-Plus 回填）");
    }

    @Test
    void update_application_rejects_non_owner() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(OTHER_USER_ID));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.updateApplication(LOGIN_USER_ID, newProcurementSaveVO(APPLICATION_ID)));

        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
        verify(itemService, never()).replaceItems(anyLong(), any());
    }

    @Test
    void update_application_rejects_approving_status() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 1));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.updateApplication(LOGIN_USER_ID, newProcurementSaveVO(APPLICATION_ID)));

        assertEquals(ErrorCodeConstants.APPLICATION_UPDATE_FAIL_APPROVING.getCode(), ex.getCode());
    }

    @Test
    void update_application_regenerates_no_when_season_or_category_changed() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(LOGIN_USER_ID));
        when(codeService.generateApplicationNo("2028", "加工件")).thenReturn("2028-JGJ-0003");
        ProcurementApplicationSaveVO saveVO = newProcurementSaveVO(APPLICATION_ID);
        saveVO.setSeason("2028赛季");
        saveVO.setCategory1("加工件");

        applicationService.updateApplication(LOGIN_USER_ID, saveVO);

        ArgumentCaptor<ProcurementApplicationDO> captor = ArgumentCaptor.forClass(ProcurementApplicationDO.class);
        verify(applicationMapper, times(2)).updateById(captor.capture());
        // 第 1 次是字段更新（含新编号），第 2 次是明细汇总金额
        assertEquals("2028-JGJ-0003", captor.getAllValues().get(0).getApplicationNo());
        assertEquals("2028", captor.getAllValues().get(0).getSeason());
    }

    @Test
    void delete_application_rejects_submitted() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER, 1));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.deleteApplication(LOGIN_USER_ID, APPLICATION_ID));

        assertEquals(ErrorCodeConstants.APPLICATION_DELETE_FAIL_SUBMITTED.getCode(), ex.getCode());
        verify(applicationMapper, never()).deleteById(anyLong());
    }

    @Test
    void delete_application_removes_items_and_invoices() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(LOGIN_USER_ID));

        applicationService.deleteApplication(LOGIN_USER_ID, APPLICATION_ID);

        verify(itemService).deleteByApplicationId(APPLICATION_ID);
        verify(invoiceMapper).deleteByApplicationId(APPLICATION_ID);
        verify(applicationMapper).deleteById(APPLICATION_ID);
    }

    // ========== 查询越权 ==========

    @Test
    void get_application_for_user_hides_other_users_record() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(OTHER_USER_ID));
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(ProcurementDataScope.self(LOGIN_USER_ID));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.getApplicationForUser(APPLICATION_ID, LOGIN_USER_ID));
        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());

        // 查询权限 + data_scope=1（全部）可见
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(ProcurementDataScope.all(LOGIN_USER_ID));
        assertEquals(APPLICATION_ID, applicationService.getApplicationForUser(APPLICATION_ID, LOGIN_USER_ID).getId());
    }

    @Test
    void page_forces_start_user_scope_for_non_admin() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setStartUserId(OTHER_USER_ID); // 前端伪造他人 id
        when(applicationMapper.selectPage(any(ProcurementApplicationPageReqVO.class), any(ProcurementDataScope.class)))
                .thenReturn(PageResult.empty());
        ProcurementDataScope self = ProcurementDataScope.self(LOGIN_USER_ID);
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(self);

        applicationService.getApplicationPage(reqVO, LOGIN_USER_ID);
        // 非授权者：传给 mapper 的范围是 SELF，mapper 内强制 startUserId=登录用户，忽略前端伪造值
        verify(applicationMapper).selectPage(reqVO, self);
        verify(applicationMapper, never()).selectPage(eq(reqVO), org.mockito.ArgumentMatchers
                .<ProcurementDataScope>argThat(scope -> scope != null
                        && OTHER_USER_ID.equals(scope.getLoginUserId())));
    }

    @Test
    void department_scope_keeps_dept_filter_and_start_user_narrowing() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setStartUserId(OTHER_USER_ID); // 他部门申请人（伪造）
        ProcurementDataScope dept = ProcurementDataScope.dept(LOGIN_USER_ID, java.util.Set.of(DEPT_ID));
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(dept);
        when(applicationMapper.selectPage(any(ProcurementApplicationPageReqVO.class), any(ProcurementDataScope.class)))
                .thenReturn(PageResult.empty());

        applicationService.getApplicationPage(reqVO, LOGIN_USER_ID);

        // 部门范围：范围对象带 deptIds，mapper 的 where 在「本人或本部门」内再叠加 startUserId；
        // 伪造他部门 startUserId 只会在该范围内收窄（交集为空），不会突破部门范围
        verify(applicationMapper).selectPage(reqVO, dept);
        assertFalse(dept.isAll());
        assertFalse(dept.isSelfOnly());
        assertTrue(dept.getDeptIds().contains(DEPT_ID));
    }

    // ========== OA-04 状态过滤 / OA-05,12 统计 ==========

    @Test
    void page_rejects_conflicting_single_and_multi_status_filter() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setBusinessStatus(ProcurementBusinessStatusEnum.SUBMITTED.getStatus());
        reqVO.setBusinessStatuses(List.of(ProcurementBusinessStatusEnum.APPROVING.getStatus()));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.getApplicationPage(reqVO, LOGIN_USER_ID));

        assertEquals(new ErrorCode(400, "").getCode(), ex.getCode());
        verify(applicationMapper, never()).selectPage(any(ProcurementApplicationPageReqVO.class),
                any(ProcurementDataScope.class));
    }

    @Test
    void page_rejects_invalid_status_in_multi_filter() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setBusinessStatuses(List.of(1, 8));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.getApplicationPage(reqVO, LOGIN_USER_ID));

        assertEquals(400, ex.getCode());
    }

    @Test
    void page_accepts_consistent_single_status_both_forms() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setBusinessStatus(1);
        reqVO.setBusinessStatuses(List.of(1));
        ProcurementDataScope self = ProcurementDataScope.self(LOGIN_USER_ID);
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(self);
        when(applicationMapper.selectPage(any(ProcurementApplicationPageReqVO.class), any(ProcurementDataScope.class)))
                .thenReturn(PageResult.empty());

        // 兼容旧的单值参数：同时给出等价集合不报错
        applicationService.getApplicationPage(reqVO, LOGIN_USER_ID);
        verify(applicationMapper).selectPage(reqVO, self);
    }

    @Test
    void statistics_maps_eight_statuses_and_bigdecimal_amount() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        ProcurementDataScope scope = ProcurementDataScope.self(LOGIN_USER_ID);
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(scope);
        Map<String, Object> row = new java.util.HashMap<>();
        row.put("totalCount", 10L);
        row.put("status0", 1L);
        row.put("status1", 2L);
        row.put("status2", 1L);
        row.put("status3", 3L);
        row.put("status4", 1L);
        row.put("status5", 1L);
        row.put("status6", 1L);
        row.put("status7", 0L);
        row.put("approvedAmount", new BigDecimal("1234.5"));
        when(applicationMapper.selectStatistics(reqVO, scope)).thenReturn(row);

        ProcurementApplicationStatisticsRespVO resp = applicationService.getApplicationStatistics(reqVO, LOGIN_USER_ID);

        assertEquals(10L, resp.getTotalCount());
        assertEquals(8, resp.getStatusCounts().size());
        long sum = resp.getStatusCounts().stream()
                .mapToLong(item -> item.getCount())
                .sum();
        assertEquals(10L, sum);
        assertEquals(3L, resp.getInFlightCount()); // 1 + 2
        assertEquals(4L, resp.getApprovedCount()); // 3 + 6 + 7
        assertEquals("1234.50", resp.getApprovedAmount());
    }

    @Test
    void statistics_returns_zero_amount_and_counts_when_no_data() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        ProcurementDataScope scope = ProcurementDataScope.all(LOGIN_USER_ID);
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(scope);
        when(applicationMapper.selectStatistics(reqVO, scope)).thenReturn(Map.of());

        ProcurementApplicationStatisticsRespVO resp = applicationService.getApplicationStatistics(reqVO, LOGIN_USER_ID);

        assertEquals(0L, resp.getTotalCount());
        assertEquals(8, resp.getStatusCounts().size());
        resp.getStatusCounts().forEach(item -> assertEquals(0L, item.getCount()));
        assertEquals(0L, resp.getInFlightCount());
        assertEquals(0L, resp.getApprovedCount());
        assertEquals("0.00", resp.getApprovedAmount());
    }

    @Test
    void statistics_validates_status_filter_and_uses_same_scope() {
        ProcurementApplicationPageReqVO reqVO = new ProcurementApplicationPageReqVO();
        reqVO.setBusinessStatuses(List.of(3, 6, 7));
        ProcurementDataScope dept = ProcurementDataScope.dept(LOGIN_USER_ID, java.util.Set.of(DEPT_ID));
        when(dataScopeResolver.resolve(LOGIN_USER_ID)).thenReturn(dept);
        when(applicationMapper.selectStatistics(reqVO, dept)).thenReturn(Map.of());

        applicationService.getApplicationStatistics(reqVO, LOGIN_USER_ID);
        verify(applicationMapper).selectStatistics(reqVO, dept);
        verify(dataScopeResolver).resolve(LOGIN_USER_ID);
    }

    @Test
    void reconcile_delegates_to_processor_with_operator() {
        ProcurementReconcileReqVO reqVO = new ProcurementReconcileReqVO();
        reqVO.setId(APPLICATION_ID);
        ProcurementReconcileRespVO expected = new ProcurementReconcileRespVO();
        expected.setChecked(1);
        when(reconcileProcessor.reconcile(reqVO, LOGIN_USER_ID)).thenReturn(expected);

        ProcurementReconcileRespVO actual = applicationService.reconcile(reqVO, LOGIN_USER_ID);

        assertEquals(1, actual.getChecked());
        verify(reconcileProcessor).reconcile(reqVO, LOGIN_USER_ID);
    }

    // ========== 提交审批 ==========

    @Test
    void submit_recalculates_total_and_starts_bpm_with_server_amount() {
        ProcurementApplicationDO application = draft(LOGIN_USER_ID);
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application);
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(new BigDecimal("123456.78"));
        when(applicationDbAccess.occupyProcessInstanceId(APPLICATION_ID, PLACEHOLDER)).thenReturn(true);
        when(bpmGateway.startProcess(any(), eq(LEADER_ID))).thenReturn(PROCESS_INSTANCE_ID);
        when(applicationDbAccess.fillProcessInstanceId(APPLICATION_ID, PLACEHOLDER, PROCESS_INSTANCE_ID)).thenReturn(true);

        String processInstanceId = applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, "请审批");

        assertEquals(PROCESS_INSTANCE_ID, processInstanceId);
        // 金额以服务端重算值为准写回主表
        ArgumentCaptor<ProcurementApplicationDO> updateCaptor = ArgumentCaptor.forClass(ProcurementApplicationDO.class);
        verify(applicationMapper, times(1)).updateById(updateCaptor.capture());
        assertEquals(0, new BigDecimal("123456.78").compareTo(updateCaptor.getValue().getTotalAmount()));
        // 发起时携带的就是重算后的金额
        assertEquals(0, new BigDecimal("123456.78").compareTo(application.getTotalAmount()));
        verify(bpmGateway).startProcess(application, LEADER_ID);
        // 先占位、后回填，顺序不可颠倒
        var inOrder = org.mockito.Mockito.inOrder(applicationDbAccess, bpmGateway);
        inOrder.verify(applicationDbAccess).occupyProcessInstanceId(APPLICATION_ID, PLACEHOLDER);
        inOrder.verify(bpmGateway).startProcess(application, LEADER_ID);
        inOrder.verify(applicationDbAccess).fillProcessInstanceId(APPLICATION_ID, PLACEHOLDER, PROCESS_INSTANCE_ID);
    }

    @Test
    void submit_rejects_zero_total_amount() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(LOGIN_USER_ID));
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(BigDecimal.ZERO);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_ITEM_EMPTY.getCode(), ex.getCode());
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    void submit_rejects_second_submit_when_placeholder_occupied() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(LOGIN_USER_ID));
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(new BigDecimal("10.00"));
        // 并发场景：另一请求已占位
        when(applicationDbAccess.occupyProcessInstanceId(APPLICATION_ID, PLACEHOLDER)).thenReturn(false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_SUBMIT_PROCESS_EXISTS.getCode(), ex.getCode());
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    void submit_rejects_application_with_existing_process_instance() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVED.getStatus(), PROCESS_INSTANCE_ID, 2));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_SUBMIT_STATUS_INVALID.getCode(), ex.getCode());
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    void submit_rejects_non_owner() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(draft(OTHER_USER_ID));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    void resubmit_rejected_uses_conditional_occupy_with_old_instance_id() {
        ProcurementApplicationDO application = application(LOGIN_USER_ID,
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PROCESS_INSTANCE_ID, 2);
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application);
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(new BigDecimal("200.00"));
        when(applicationDbAccess.occupyProcessInstanceIdFromRejected(APPLICATION_ID, PROCESS_INSTANCE_ID, PLACEHOLDER))
                .thenReturn(true);
        when(bpmGateway.startProcess(any(), eq(LEADER_ID))).thenReturn("900002");
        when(applicationDbAccess.fillProcessInstanceId(APPLICATION_ID, PLACEHOLDER, "900002")).thenReturn(true);

        String processInstanceId = applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, "改金额后重提");

        assertEquals("900002", processInstanceId);
        // 不再走「有实例号就拒绝」；改用 REJECTED + 旧实例号 的条件占位
        verify(applicationDbAccess).occupyProcessInstanceIdFromRejected(APPLICATION_ID, PROCESS_INSTANCE_ID, PLACEHOLDER);
        verify(applicationDbAccess, never()).occupyProcessInstanceId(anyLong(), anyString());
        // 新流程变量采用重算后的最新金额
        assertEquals(0, new BigDecimal("200.00").compareTo(application.getTotalAmount()));
        verify(bpmGateway).startProcess(application, LEADER_ID);
        verify(applicationDbAccess).fillProcessInstanceId(APPLICATION_ID, PLACEHOLDER, "900002");
    }

    @Test
    void resubmit_rejected_rejected_when_conditional_occupy_fails() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(application(LOGIN_USER_ID,
                ProcurementBusinessStatusEnum.REJECTED.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(new BigDecimal("200.00"));
        // 并发：另一请求已把状态/实例号改走
        when(applicationDbAccess.occupyProcessInstanceIdFromRejected(APPLICATION_ID, PROCESS_INSTANCE_ID, PLACEHOLDER))
                .thenReturn(false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_SUBMIT_PROCESS_EXISTS.getCode(), ex.getCode());
        verify(bpmGateway, never()).startProcess(any(), any());
    }

    @Test
    void concurrent_submit_only_one_request_starts_bpm() throws Exception {
        // 每个请求读到各自的快照（与真实数据库一致），避免共享 DO 被第一个线程改写状态后
        // 其余线程提前看到 SUBMITTED 而走不到条件占位
        when(applicationMapper.selectById(APPLICATION_ID)).thenAnswer(invocation -> draft(LOGIN_USER_ID));
        when(itemService.calculateTotalAmount(APPLICATION_ID)).thenReturn(new BigDecimal("10.00"));
        AtomicBoolean occupied = new AtomicBoolean(false);
        // 条件占位的原子语义：只有一个线程能成功
        when(applicationDbAccess.occupyProcessInstanceId(eq(APPLICATION_ID), anyString()))
                .thenAnswer(invocation -> occupied.compareAndSet(false, true));
        when(bpmGateway.startProcess(any(), any())).thenReturn("900003");
        when(applicationDbAccess.fillProcessInstanceId(anyLong(), anyString(), anyString())).thenReturn(true);

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return "OK:" + applicationService.submitApplication(LOGIN_USER_ID, APPLICATION_ID, null);
                    } catch (ServiceException ex) {
                        return "ERR:" + ex.getCode();
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int success = 0;
            int rejected = 0;
            for (Future<String> future : futures) {
                String result = future.get(10, TimeUnit.SECONDS);
                if (result.startsWith("OK:")) {
                    success++;
                } else if (result.equals("ERR:" + ErrorCodeConstants.APPLICATION_SUBMIT_PROCESS_EXISTS.getCode())) {
                    rejected++;
                }
            }
            assertEquals(1, success, "并发提交只能有一个成功");
            assertEquals(threads - 1, rejected, "其余请求必须以提交失败拒绝，不得发起第二个流程");
            verify(bpmGateway, times(1)).startProcess(any(), any());
        } finally {
            pool.shutdownNow();
        }
    }

    // ========== 取消 ==========

    @Test
    void cancel_clears_placeholder_without_calling_bpm() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PLACEHOLDER, 1));

        applicationService.cancelApplication(LOGIN_USER_ID, APPLICATION_ID, "取消");

        verify(bpmGateway, never()).cancelProcess(any(), any());
        verify(applicationDbAccess).clearProcessInstanceId(APPLICATION_ID, PLACEHOLDER);
    }

    @Test
    void cancel_calls_bpm_then_conditionally_updates() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(applicationDbAccess.updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), "取消")).thenReturn(true);

        applicationService.cancelApplication(LOGIN_USER_ID, APPLICATION_ID, "取消");

        var inOrder = org.mockito.Mockito.inOrder(bpmGateway, applicationDbAccess);
        inOrder.verify(bpmGateway).cancelProcess(any(), eq("取消"));
        inOrder.verify(applicationDbAccess).updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.CANCELLED.getStatus(), "取消");
    }

    @Test
    void cancel_rejects_finished_application() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVED.getStatus(), PROCESS_INSTANCE_ID, 2));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.cancelApplication(LOGIN_USER_ID, APPLICATION_ID, null));

        assertEquals(ErrorCodeConstants.APPLICATION_CANCEL_STATUS_INVALID.getCode(), ex.getCode());
        verify(bpmGateway, never()).cancelProcess(any(), any());
    }

    // ========== BPM 回调 ==========

    @Test
    void callback_running_moves_submitted_to_approving() {
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.SUBMITTED.getStatus(), PROCESS_INSTANCE_ID, 1));
        when(applicationDbAccess.markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID)).thenReturn(true);

        boolean updated = applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                APPLICATION_NO, ProcurementBusinessStatusEnum.APPROVING.getStatus(), null);

        assertTrue(updated);
        verify(applicationDbAccess).markApproving(APPLICATION_ID, PROCESS_INSTANCE_ID);
    }

    @Test
    void callback_approved_uses_conditional_update() {
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(applicationDbAccess.updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意")).thenReturn(true);

        boolean updated = applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                APPLICATION_NO, ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意");

        assertTrue(updated);
        verify(applicationDbAccess).updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意");
    }

    @Test
    void callback_replay_returns_false_and_never_overwrites() {
        // 重放：同一 APPROVE 事件第二次到达，条件更新 0 行
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVED.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(applicationDbAccess.updateStatusByProcessInstance(anyLong(), anyString(), anyInt(), any()))
                .thenReturn(false);

        boolean updated = applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                APPLICATION_NO, ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意");

        assertFalse(updated);
        // 不会绕过 DbAccess 直接 updateById 改状态
        verify(applicationMapper, never()).updateById(any(ProcurementApplicationDO.class));
    }

    @Test
    void callback_ignores_unknown_process_instance() {
        when(applicationMapper.selectByProcessInstanceId("404")).thenReturn(null);

        assertFalse(applicationService.updateApplicationStatusByProcessInstance("404", APPLICATION_NO,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), null));
        verify(applicationDbAccess, never()).updateStatusByProcessInstance(anyLong(), anyString(), anyInt(), any());
    }

    @Test
    void callback_rejects_mismatched_business_key() {
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));

        assertFalse(applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                "2027-DJ-9999", ProcurementBusinessStatusEnum.APPROVED.getStatus(), null));
        verify(applicationDbAccess, never()).updateStatusByProcessInstance(anyLong(), anyString(), anyInt(), any());
    }

    @Test
    void callback_ignores_unmapped_business_status() {
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));

        assertFalse(applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                APPLICATION_NO, 999, null));
        verify(applicationDbAccess, never()).updateStatusByProcessInstance(anyLong(), anyString(), anyInt(), any());
    }

    /**
     * 回归：审批通过必须写成 APPROVED(3)，不能因为二次枚举映射撞上
     * BpmProcessInstanceStatusEnum.REJECT(3) 而被写成 REJECTED(4)。
     *
     * <p>历史缺陷：监听器已把 BPM 状态 APPROVE(2) 映射成业务状态 APPROVED(3)，
     * Service 内部又调了一次 ProcurementBpmGateway.mapStatus(3)，
     * 于是 3 被当成 REJECT → 写库 REJECTED(4)，审批通过的单据显示「已驳回」。
     */
    @Test
    void callback_approved_status_is_not_double_mapped() {
        when(applicationMapper.selectByProcessInstanceId(PROCESS_INSTANCE_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(applicationDbAccess.updateStatusByProcessInstance(anyLong(), anyString(), anyInt(), any()))
                .thenReturn(true);

        boolean updated = applicationService.updateApplicationStatusByProcessInstance(PROCESS_INSTANCE_ID,
                APPLICATION_NO, ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意");

        assertTrue(updated);
        // 必须是 APPROVED(3)，绝不能是 REJECTED(4)
        verify(applicationDbAccess).updateStatusByProcessInstance(APPLICATION_ID, PROCESS_INSTANCE_ID,
                ProcurementBusinessStatusEnum.APPROVED.getStatus(), "同意");
        verify(applicationDbAccess, never()).updateStatusByProcessInstance(anyLong(), anyString(),
                eq(ProcurementBusinessStatusEnum.REJECTED.getStatus()), any());
    }

    // ========== 后置状态 ==========

    @Test
    void purchase_requires_approved_status() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(LOGIN_USER_ID, ProcurementBusinessStatusEnum.APPROVING.getStatus(), PROCESS_INSTANCE_ID, 2));
        when(applicationMapper.updatePurchased(APPLICATION_ID)).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.purchaseApplication(LOGIN_USER_ID, APPLICATION_ID, null));
        assertEquals(ErrorCodeConstants.APPLICATION_CALLBACK_STATUS_INVALID.getCode(), ex.getCode());
    }

    @Test
    void close_requires_owner() {
        when(applicationMapper.selectById(APPLICATION_ID)).thenReturn(
                application(OTHER_USER_ID, ProcurementBusinessStatusEnum.PURCHASED.getStatus(), PROCESS_INSTANCE_ID, 3));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> applicationService.closeApplication(LOGIN_USER_ID, APPLICATION_ID, null));
        assertEquals(ErrorCodeConstants.APPLICATION_NOT_OWNER.getCode(), ex.getCode());
    }

    // ========== 发起流程的入参（BPM 契约） ==========

    @Test
    void bpm_gateway_sends_server_amount_as_string_variable() throws Exception {
        // 校验 Gateway 自己组装 BPM 入参的逻辑（金额以字符串进流程变量、businessKey=申请编号）
        ProcurementBpmGateway gateway = new ProcurementBpmGateway();
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "bpmProcessInstanceApi", bpmProcessInstanceApi);
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "adminUserApi", adminUserApi);
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(enabledUser(LEADER_ID)));
        ProcurementApplicationDO application = draft(LOGIN_USER_ID);
        application.setTotalAmount(new BigDecimal("88.50"));
        BpmProcessInstanceCreateReqDTO expected = new BpmProcessInstanceCreateReqDTO()
                .setProcessDefinitionKey(ProcurementProcessConstants.PROCESS_KEY)
                .setBusinessKey(APPLICATION_NO)
                .setVariables(Map.of());
        when(bpmProcessInstanceApi.createProcessInstance(eq(LOGIN_USER_ID), any())).thenReturn(CommonResult.success("777"));

        String processInstanceId = gateway.startProcess(application, LEADER_ID);

        assertEquals("777", processInstanceId);
        ArgumentCaptor<BpmProcessInstanceCreateReqDTO> captor = ArgumentCaptor.forClass(BpmProcessInstanceCreateReqDTO.class);
        verify(bpmProcessInstanceApi).createProcessInstance(eq(LOGIN_USER_ID), captor.capture());
        BpmProcessInstanceCreateReqDTO reqDTO = captor.getValue();
        assertEquals(ProcurementProcessConstants.PROCESS_KEY, reqDTO.getProcessDefinitionKey());
        assertEquals(APPLICATION_NO, reqDTO.getBusinessKey());
        Map<String, Object> variables = reqDTO.getVariables();
        assertEquals("88.50", variables.get(ProcurementProcessConstants.VARIABLE_TOTAL_AMOUNT));
        assertEquals(LEADER_ID, variables.get(ProcurementProcessConstants.VARIABLE_DEPT_LEADER_USER_ID));
        assertEquals(LOGIN_USER_ID, variables.get(ProcurementProcessConstants.VARIABLE_START_USER_ID));
        assertEquals(expected.getBusinessKey(), reqDTO.getBusinessKey());
    }

    @Test
    void bpm_gateway_throws_when_bpm_returns_error() throws Exception {
        ProcurementBpmGateway gateway = new ProcurementBpmGateway();
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "bpmProcessInstanceApi", bpmProcessInstanceApi);
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "adminUserApi", adminUserApi);
        when(adminUserApi.getUser(LEADER_ID)).thenReturn(CommonResult.success(enabledUser(LEADER_ID)));
        when(bpmProcessInstanceApi.createProcessInstance(anyLong(), any()))
                .thenReturn(CommonResult.error(1, "审批人为空"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> gateway.startProcess(draft(LOGIN_USER_ID), LEADER_ID));
        assertEquals(ErrorCodeConstants.APPLICATION_SUBMIT_BPM_ERROR.getCode(), ex.getCode());
    }

    @Test
    void bpm_gateway_fails_closed_when_no_dept_leader() throws Exception {
        // 没有负责人的部门：绝不把流程变量写成 null 让 BPM「空处理策略」兜底
        ProcurementBpmGateway gateway = new ProcurementBpmGateway();
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "bpmProcessInstanceApi", bpmProcessInstanceApi);
        cn.iocoder.yudao.module.system.api.dept.DeptApi deptApi = org.mockito.Mockito.mock(
                cn.iocoder.yudao.module.system.api.dept.DeptApi.class);
        org.springframework.test.util.ReflectionTestUtils.setField(gateway, "deptApi", deptApi);
        cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO dept =
                new cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO();
        dept.setId(DEPT_ID);
        dept.setParentId(0L);
        when(deptApi.getDept(DEPT_ID)).thenReturn(CommonResult.success(dept));
        ProcurementApplicationDO application = draft(LOGIN_USER_ID);
        application.setDeptLeaderUserId(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> gateway.startProcess(application, null));

        assertEquals(ErrorCodeConstants.APPLICATION_NO_DEPT_LEADER.getCode(), ex.getCode());
        verify(bpmProcessInstanceApi, never()).createProcessInstance(anyLong(), any());
    }

    // ========== 测试辅助 ==========

    private static AdminUserRespDTO enabledUser(Long userId) {
        AdminUserRespDTO user = new AdminUserRespDTO();
        user.setId(userId);
        user.setStatus(cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus());
        return user;
    }

    private static ProcurementApplicationDO draft(Long startUserId) {
        return application(startUserId, ProcurementBusinessStatusEnum.DRAFT.getStatus(), null, null);
    }

    private static ProcurementApplicationDO application(Long startUserId, Integer businessStatus,
                                                        String processInstanceId, Integer version) {
        return ProcurementApplicationDO.builder()
                .id(APPLICATION_ID)
                .applicationNo(APPLICATION_NO)
                .season("2027")
                .category1("标准件")
                .totalAmount(new BigDecimal("10.00"))
                .businessStatus(businessStatus)
                .startUserId(startUserId)
                .deptId(DEPT_ID)
                .deptLeaderUserId(LEADER_ID)
                .processInstanceId(processInstanceId)
                .build();
    }

    private static ProcurementApplicationSaveVO newProcurementSaveVO() {
        return newProcurementSaveVO(null);
    }

    private static ProcurementApplicationSaveVO newProcurementSaveVO(Long id) {
        ProcurementItemSaveVO item = new ProcurementItemSaveVO();
        item.setMaterialName("联轴器");
        item.setUnit("个");
        item.setQuantity(new BigDecimal("3"));
        item.setUnitPrice(new BigDecimal("12.50"));
        ProcurementApplicationSaveVO saveVO = new ProcurementApplicationSaveVO();
        saveVO.setId(id);
        saveVO.setSeason("2027赛季");
        saveVO.setCategory1("标准件");
        saveVO.setRemark("测试");
        saveVO.setItems(List.of(item));
        return saveVO;
    }

}
