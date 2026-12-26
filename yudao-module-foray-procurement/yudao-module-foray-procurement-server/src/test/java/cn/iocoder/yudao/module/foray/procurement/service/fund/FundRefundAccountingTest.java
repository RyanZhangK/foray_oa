package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundLedgerDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundPaymentDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundReconciliationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRefundDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRefundItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRepaymentItemDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundLedgerMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundPaymentMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundQueryMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundReconciliationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRefundItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRefundMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRepaymentItemMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundRepaymentMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 退款登记的对账口径（真实 createRefund 方法，mock mapper 与台账查询）：
 * 未结退款不产生应收；已结清后退款产生应收；退款压到已登记归还会冻结冲突份额。
 */
@ExtendWith(MockitoExtension.class)
class FundRefundAccountingTest {

    private static final Long USER = 7L;

    @Mock private FundSupport support;
    @Mock private FundRefundMapper refundMapper;
    @Mock private FundRefundItemMapper refundItemMapper;
    @Mock private FundPaymentMapper paymentMapper;
    @Mock private FundRepaymentMapper repaymentMapper;
    @Mock private FundRepaymentItemMapper repaymentItemMapper;
    @Mock private FundReconciliationMapper reconciliationMapper;
    @Mock private FundLedgerMapper ledgerMapper;
    @Mock private FundQueryMapper queryMapper;
    @Mock private ProcurementApplicationMapper applicationMapper;
    @Mock private FundLedgerService ledgerService;

    @InjectMocks private FundRefundService service;

    private final AtomicLong refundIds = new AtomicLong(100);
    private final AtomicLong itemIds = new AtomicLong(200);
    private final List<FundRefundItemDO> insertedItems = new ArrayList<>();
    private final List<FundLedgerDO> appendedLedger = new ArrayList<>();
    private final List<FundReconciliationDO> insertedReconciliations = new ArrayList<>();
    private final Map<Long, FundRefundDO> refunds = new LinkedHashMap<>();
    private FundPaymentDO payment;
    private String ledgerType;
    private BigDecimal ledgerAmount;

    @BeforeEach
    void setUp() throws Exception {
        lenient().when(support.loginUserId()).thenReturn(USER);
        lenient().when(support.loginTenantId()).thenReturn(1L);
        lenient().when(support.loginName()).thenReturn("tester");
        lenient().when(support.voucherIdsOf(anyString(), anyLong())).thenReturn(List.of());
        lenient().when(support.appendLedger(any())).thenAnswer(inv -> {
            FundLedgerDO e = ((FundLedgerDO.FundLedgerDOBuilder) inv.getArgument(0)).build();
            appendedLedger.add(e);
            return e;
        });
        // 幂等守卫在单测中直接执行业务动作
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(6)).get())
                .when(support).execute(anyString(), anyString(), any(), anyString(), any(), any(), any());

        lenient().when(refundMapper.insert(any(FundRefundDO.class))).thenAnswer(inv -> {
            FundRefundDO r = inv.getArgument(0);
            r.setId(refundIds.incrementAndGet());
            refunds.put(r.getId(), r);
            return 1;
        });
        lenient().when(refundMapper.updateById(any(FundRefundDO.class))).thenReturn(1);
        lenient().when(refundMapper.selectByIdAndTenant(anyLong(), anyLong())).thenAnswer(inv -> refunds.get(inv.getArgument(0)));
        lenient().when(refundItemMapper.insert(any(FundRefundItemDO.class))).thenAnswer(inv -> {
            FundRefundItemDO it = inv.getArgument(0);
            it.setId(itemIds.incrementAndGet());
            insertedItems.add(it);
            return 1;
        });
        lenient().when(refundItemMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(insertedItems));
        lenient().when(reconciliationMapper.insert(any(FundReconciliationDO.class))).thenAnswer(inv -> {
            insertedReconciliations.add(inv.getArgument(0));
            return 1;
        });
        lenient().when(reconciliationMapper.selectList(any())).thenReturn(List.of());

        payment = FundPaymentDO.builder().id(1L).applicationId(1000L).purchaseId(2000L)
                .sourceType("PERSONAL").payerUserId(USER).payerName("payer")
                .amount(new BigDecimal("800.00")).reversedAmount(BigDecimal.ZERO).build();
        lenient().when(paymentMapper.selectByIdAndTenant(1L, 1L)).thenReturn(payment);
        lenient().when(paymentMapper.selectByIdForUpdate(1L, 1L)).thenReturn(payment);
    }

    private void ledger(BigDecimal net, BigDecimal confirmed, BigDecimal open) {
        lenient().when(ledgerService.netOf(any(FundPaymentDO.class))).thenReturn(net);
        lenient().when(ledgerService.cOf(any(FundPaymentDO.class))).thenReturn(confirmed);
        lenient().when(ledgerService.fOf(any(FundPaymentDO.class))).thenReturn(open);
    }

    private Map<String, Object> body(String amount) {
        Map<String, Object> alloc = new LinkedHashMap<>();
        alloc.put("paymentId", 1L);
        alloc.put("amount", amount);
        alloc.put("sourceType", "PERSONAL");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("idempotencyKey", "test-key");
        body.put("refundDate", LocalDate.now().toString());
        body.put("totalAmount", amount);
        body.put("reason", "退款测试");
        body.put("allocations", List.of(alloc));
        return body;
    }

    @Test
    void unconfirmed_refund_reduces_outstanding_without_receivable_or_conflict() {
        ledger(new BigDecimal("800.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        service.createRefund(body("300.00"));

        assertEquals(1, insertedItems.size());
        assertEquals(new BigDecimal("300.00"), insertedItems.get(0).getAmount());
        assertEquals(1, appendedLedger.size());
        assertEquals("REFUND_REGISTERED", appendedLedger.get(0).getBizType());
        assertEquals(new BigDecimal("300.00"), appendedLedger.get(0).getAmount());
        verify(reconciliationMapper, never()).insert(any(FundReconciliationDO.class));
    }

    @Test
    void refund_after_settlement_creates_receivable_for_the_shortfall() {
        ledger(new BigDecimal("800.00"), new BigDecimal("800.00"), BigDecimal.ZERO);
        service.createRefund(body("100.00"));

        assertEquals(1, insertedReconciliations.size());
        FundReconciliationDO rec = insertedReconciliations.get(0);
        assertEquals("RECEIVABLE", rec.getType());
        assertEquals(new BigDecimal("100.00"), rec.getAmount());
        assertEquals("OPEN", rec.getStatus());
        verify(reconciliationMapper, times(1)).insert(any(FundReconciliationDO.class));
    }

    @Test
    void refund_into_registered_repayment_freezes_conflict_share_for_review() {
        ledger(new BigDecimal("800.00"), new BigDecimal("300.00"), new BigDecimal("800.00"));
        when(repaymentItemMapper.selectList(any())).thenReturn(List.of(
                FundRepaymentItemDO.builder().id(1L).repaymentId(9L).paymentId(1L)
                        .amount(new BigDecimal("800.00")).confirmedAmount(new BigDecimal("300.00"))
                        .reversedAmount(BigDecimal.ZERO).voidedAmount(BigDecimal.ZERO).build()));
        service.createRefund(body("200.00"));

        assertEquals(1, insertedReconciliations.size());
        FundReconciliationDO rec = insertedReconciliations.get(0);
        assertEquals("REFUND_CONFLICT", rec.getType());
        assertEquals(9L, rec.getRepaymentId());
        assertEquals(new BigDecimal("200.00"), rec.getAmount());
        assertEquals("OPEN", rec.getStatus());
        assertEquals(1, appendedLedger.size());
        assertEquals(new BigDecimal("200.00"), appendedLedger.get(0).getAmount());
    }

    @Test
    void refund_above_remaining_refundable_amount_is_rejected() {
        ledger(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.createRefund(body("200.00")));
        assertEquals(ErrorCodeConstants.FUND_REFUND_EXCEEDS_REMAINING.getCode(), ex.getCode());
        verify(refundMapper, never()).insert(any(FundRefundDO.class));
        verify(reconciliationMapper, never()).insert(any(FundReconciliationDO.class));
    }
}
