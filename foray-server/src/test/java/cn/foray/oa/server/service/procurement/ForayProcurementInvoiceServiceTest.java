package cn.foray.oa.server.service.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceListRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceSaveReqVO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementInvoiceDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementInvoiceMapper;
import cn.foray.oa.server.enums.ForayErrorCodeConstants;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 发票服务的两条硬边界：<b>合计金额</b>与<b>权限跟随采购单所属组</b>。
 *
 * <p>为什么不启 Spring 上下文：这里要守的分支全在「采购单存不存在 / 调用者的可见组是什么 /
 * 发票挂在哪个组」这几个输入的组合上，用假 mapper 能把组合穷举得比真库更干净。
 * 真库联调留给验证 agent 的接口级测试。
 *
 * <p>权限断言的写法：只断 {@link ServiceException#getCode()}，不断 message——
 * 文案会改，错误码是前后端契约。
 */
class ForayProcurementInvoiceServiceTest {

    private static final Long PROCUREMENT_ID = 12L;
    private static final Long MECHANICAL_DEPT = 155L;
    private static final Long ELECTRONIC_DEPT = 200L;

    private ForayProcurementInvoiceServiceImpl service;
    private ForayProcurementInvoiceMapper invoiceMapper;
    private ForayProcurementMapper procurementMapper;
    private ForayProcurementGroupMapper groupMapper;
    private ForayDataScopeHelper dataScopeHelper;

    @BeforeEach
    void setUp() throws Exception {
        service = new ForayProcurementInvoiceServiceImpl();
        invoiceMapper = mock(ForayProcurementInvoiceMapper.class);
        procurementMapper = mock(ForayProcurementMapper.class);
        groupMapper = mock(ForayProcurementGroupMapper.class);
        dataScopeHelper = mock(ForayDataScopeHelper.class);

        inject(service, "invoiceMapper", invoiceMapper);
        inject(service, "procurementMapper", procurementMapper);
        inject(service, "dataScopeHelper", dataScopeHelper);

        // 真实的闸门 + 假的组表：权限判定逻辑本身要在测试里跑，不能也 mock 掉
        ForayProcurementAccessGuard guard = new ForayProcurementAccessGuard();
        inject(guard, "groupMapper", groupMapper);
        inject(service, "accessGuard", guard);

        when(procurementMapper.selectById(PROCUREMENT_ID)).thenReturn(procurement(PROCUREMENT_ID));
    }

    // ==================== 合计金额 ====================

    @Test
    @DisplayName("列表：两张发票合计 120.75，开票日期保持纯日期，录入时间转毫秒")
    void list_sumsAmounts() {
        dataScopeAdmin();
        ForayProcurementInvoiceDO first = invoice(1L, "100.50", LocalDate.of(2026, 11, 29));
        first.setCreateTime(LocalDateTime.of(2026, 11, 29, 19, 39, 4));
        ForayProcurementInvoiceDO second = invoice(2L, "20.25", null);
        when(invoiceMapper.selectListByProcurementId(PROCUREMENT_ID)).thenReturn(List.of(first, second));

        ForayProcurementInvoiceListRespVO respVO = service.getInvoiceList(PROCUREMENT_ID, 285L);

        assertEquals(new BigDecimal("120.75"), respVO.getTotalAmount());
        assertEquals(2, respVO.getCount());
        assertEquals(2, respVO.getList().size());
        ForayProcurementInvoiceRespVO head = respVO.getList().get(0);
        assertEquals(LocalDate.of(2026, 11, 29), head.getIssuedDate());
        assertEquals(Long.valueOf(first.getCreateTime().atZone(ForayDueRule.ZONE).toInstant().toEpochMilli()),
                head.getCreateTime());
        // 开票日期为空的那张也要出现，不能被过滤掉
        assertNull(respVO.getList().get(1).getIssuedDate());
    }

    @Test
    @DisplayName("列表：没有发票时合计返回 0.00，而不是 null 或 0")
    void list_emptyTotalIsZeroWithTwoDecimals() {
        dataScopeAdmin();
        when(invoiceMapper.selectListByProcurementId(PROCUREMENT_ID)).thenReturn(List.of());

        ForayProcurementInvoiceListRespVO respVO = service.getInvoiceList(PROCUREMENT_ID, 285L);

        assertEquals(0, respVO.getCount());
        assertEquals(List.of(), respVO.getList());
        assertNotNull(respVO.getTotalAmount());
        assertEquals(2, respVO.getTotalAmount().scale());
        assertEquals(0, respVO.getTotalAmount().compareTo(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("列表：采购单不存在时报采购单不存在，不是空列表")
    void list_procurementMissing() {
        when(procurementMapper.selectById(999L)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getInvoiceList(999L, 285L));

        assertEquals(1_100_005_001, ex.getCode());
    }

    @Test
    @DisplayName("列表：跨组读不到（队员只看本组）")
    void list_crossGroupForbidden() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(ELECTRONIC_DEPT);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getInvoiceList(PROCUREMENT_ID, 300L));

        assertEquals(1_100_009_001, ex.getCode());
    }

    // ==================== 写权限 ====================

    @Test
    @DisplayName("新增：本组成员可以录发票，金额四舍五入到两位、票号去空白")
    void create_sameGroupMemberSucceeds() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(MECHANICAL_DEPT);
        when(invoiceMapper.insert(any(ForayProcurementInvoiceDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, ForayProcurementInvoiceDO.class).setId(77L);
            return 1;
        });

        Long id = service.createInvoice(saveReq("  0321901234  ", "12.345"), 300L);

        assertEquals(77L, id);
        ArgumentCaptor<ForayProcurementInvoiceDO> captor = ArgumentCaptor.forClass(ForayProcurementInvoiceDO.class);
        verify(invoiceMapper).insert(captor.capture());
        ForayProcurementInvoiceDO saved = captor.getValue();
        assertEquals(PROCUREMENT_ID, saved.getProcurementId());
        assertEquals("0321901234", saved.getInvoiceNo());
        assertEquals(new BigDecimal("12.35"), saved.getAmount());
        assertEquals(LocalDate.of(2026, 11, 29), saved.getIssuedDate());
        assertNull(saved.getRemark());
    }

    @Test
    @DisplayName("新增：跨组写入被拒，且不会落库")
    void create_crossGroupForbidden() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(ELECTRONIC_DEPT);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.createInvoice(saveReq("0321901234", "10.00"), 300L));

        assertEquals(1_100_009_001, ex.getCode());
        verify(invoiceMapper, never()).insert(any(ForayProcurementInvoiceDO.class));
    }

    @Test
    @DisplayName("新增：访客角色被角色层拦住（只读账号即便部门对得上也不能写）")
    void create_guestBlocked() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(MECHANICAL_DEPT);
        org.mockito.Mockito.doThrow(new ServiceException(
                        cn.foray.oa.server.enums.ForayErrorCodeConstants.WRITE_FORBIDDEN))
                .when(dataScopeHelper).requireWritable(300L);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.createInvoice(saveReq("0321901234", "10.00"), 300L));

        assertEquals(1_100_009_002, ex.getCode());
        verify(invoiceMapper, never()).insert(any(ForayProcurementInvoiceDO.class));
    }

    @Test
    @DisplayName("新增：金额为 0 时拒绝（Controller 之外的入口也要守）")
    void create_zeroAmountRejected() {
        dataScopeAdmin();
        groupsOfProcurement(MECHANICAL_DEPT);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.createInvoice(saveReq("0321901234", "0.00"), 285L));

        assertEquals(1_100_005_006, ex.getCode());
        verify(invoiceMapper, never()).insert(any(ForayProcurementInvoiceDO.class));
    }

    @Test
    @DisplayName("删除：本组成员可删，逻辑删除落到 deleteById")
    void delete_sameGroupSucceeds() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(MECHANICAL_DEPT);
        when(invoiceMapper.selectById(9L)).thenReturn(invoiceAt(9L, PROCUREMENT_ID));

        service.deleteInvoice(9L, 300L);

        verify(invoiceMapper).deleteById(9L);
    }

    @Test
    @DisplayName("删除：跨组删除被拒，不会动数据")
    void delete_crossGroupForbidden() {
        dataScopeMember(MECHANICAL_DEPT);
        groupsOfProcurement(ELECTRONIC_DEPT);
        when(invoiceMapper.selectById(9L)).thenReturn(invoiceAt(9L, PROCUREMENT_ID));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.deleteInvoice(9L, 300L));

        assertEquals(1_100_009_001, ex.getCode());
        verify(invoiceMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除：发票不存在时明确报错，不静默成功")
    void delete_missingInvoice() {
        when(invoiceMapper.selectById(404L)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.deleteInvoice(404L, 285L));

        assertEquals(ForayErrorCodeConstants.PROCUREMENT_INVOICE_NOT_EXISTS.getCode(), ex.getCode());
        verify(invoiceMapper, never()).deleteById(anyLong());
    }

    // ==================== 三态推导 ====================

    @Test
    @DisplayName("三态：审批位为 1 是已通过，最近日志退回是已退回，其余是待批")
    void leaderApprovalState() {
        assertEquals(1, ForayProcurementLeaderApprovalState.stateOf(Boolean.TRUE, 2));
        assertEquals(1, ForayProcurementLeaderApprovalState.stateOf(Boolean.TRUE, null));
        assertEquals(2, ForayProcurementLeaderApprovalState.stateOf(Boolean.FALSE, 2));
        assertEquals(0, ForayProcurementLeaderApprovalState.stateOf(Boolean.FALSE, 1));
        assertEquals(0, ForayProcurementLeaderApprovalState.stateOf(Boolean.FALSE, null));
        assertEquals(0, ForayProcurementLeaderApprovalState.stateOf(null, null));
    }

    // ==================== 夹具 ====================

    private void dataScopeAdmin() {
        when(dataScopeHelper.resolve(285L)).thenReturn(scope(ForayRoleEnum.ADMIN, true, Set.of()));
    }

    private void dataScopeMember(Long deptId) {
        when(dataScopeHelper.resolve(300L)).thenReturn(scope(ForayRoleEnum.MEMBER, false, Set.of(deptId)));
    }

    private void groupsOfProcurement(Long... deptIds) {
        List<ForayProcurementGroupDO> groups = new java.util.ArrayList<>();
        for (Long deptId : deptIds) {
            ForayProcurementGroupDO group = new ForayProcurementGroupDO();
            group.setProcurementId(PROCUREMENT_ID);
            group.setDeptId(deptId);
            groups.add(group);
        }
        when(groupMapper.selectListByProcurementId(PROCUREMENT_ID)).thenReturn(groups);
    }

    private static ForayDataScopeHelper.DataScope scope(ForayRoleEnum role, boolean allGroups, Set<Long> deptIds) {
        ForayDataScopeHelper.DataScope scope = new ForayDataScopeHelper.DataScope();
        scope.setRole(role);
        scope.setAllGroups(allGroups);
        scope.setDeptIds(new java.util.HashSet<>(deptIds));
        return scope;
    }

    private static ForayProcurementDO procurement(Long id) {
        ForayProcurementDO procurement = new ForayProcurementDO();
        procurement.setId(id);
        procurement.setName("舵机");
        return procurement;
    }

    private static ForayProcurementInvoiceDO invoice(Long id, String amount, LocalDate issuedDate) {
        ForayProcurementInvoiceDO invoice = invoiceAt(id, PROCUREMENT_ID);
        invoice.setAmount(new BigDecimal(amount));
        invoice.setIssuedDate(issuedDate);
        return invoice;
    }

    private static ForayProcurementInvoiceDO invoiceAt(Long id, Long procurementId) {
        ForayProcurementInvoiceDO invoice = new ForayProcurementInvoiceDO();
        invoice.setId(id);
        invoice.setProcurementId(procurementId);
        return invoice;
    }

    private static ForayProcurementInvoiceSaveReqVO saveReq(String invoiceNo, String amount) {
        ForayProcurementInvoiceSaveReqVO reqVO = new ForayProcurementInvoiceSaveReqVO();
        reqVO.setProcurementId(PROCUREMENT_ID);
        reqVO.setInvoiceNo(invoiceNo);
        reqVO.setAmount(new BigDecimal(amount));
        reqVO.setIssuedDate(LocalDate.of(2026, 11, 29));
        return reqVO;
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

}