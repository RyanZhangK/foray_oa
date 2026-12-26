package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FundStatsServiceTest {
    private final FundStatsService service = new FundStatsService();
    private final List<FundPaymentDO> payments = new ArrayList<>();
    private final List<FundLedgerDO> ledger = new ArrayList<>();
    private final Map<String, Object> query = new HashMap<>(Map.of("startDate", "2026-12-01", "endDate", "2026-12-31"));
    private MockedStatic<SecurityFrameworkUtils> login;

    @BeforeEach void setup() throws Exception {
        for (var field : FundStatsService.class.getDeclaredFields()) {
            if (field.getType().getSimpleName().endsWith("Mapper") || field.getType() == FundSupport.class) {
                field.setAccessible(true);
                field.set(service, mock(field.getType()));
            }
        }
        when(mapper("paymentMapper", FundPaymentMapper.class).selectList(any())).thenReturn(payments);
        when(mapper("ledgerMapper", FundLedgerMapper.class).selectList(any())).thenReturn(ledger);
        login = mockStatic(SecurityFrameworkUtils.class);
        login.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(1L);
    }

    private <T> T mapper(String name, Class<T> type) throws Exception {
        var field = FundStatsService.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(service));
    }

    @AfterEach void close() { if (login != null) login.close(); }

    private void pay(long id, String source, int amount, int month) {
        FundPaymentDO p = new FundPaymentDO();
        p.setId(id); p.setPayerUserId(id); p.setPayerDeptId(id); p.setSourceType(source);
        p.setAmount(BigDecimal.valueOf(amount)); p.setPaidAt(LocalDateTime.of(2026, month, 20, 12, 0));
        payments.add(p);
    }

    @Test void sharesAndExport() {
        pay(1, "PERSONAL", 1180, 12);
        pay(2, "PUBLIC", 200, 12);
        for (String dim : List.of("fundSource", "dept")) {
            query.put("dimension", dim);
            var rows = service.breakdown(query);
            assertEquals("85.51", rows.get(0).get("sharePercent"));
            assertEquals("14.49", rows.get(1).get("sharePercent"));
            assertTrue(service.statsExport(query).contains(",85.51,"));
        }
    }

    @Test void zeroPaid() {
        query.put("dimension", "fundSource");
        assertEquals("0.00", service.breakdown(query).get(0).get("sharePercent"));
    }

    @Test void exportWidthsAndTotals() {
        String[] mine = service.myExport(query).lines().toArray(String[]::new);
        String[] team = service.advanceExport(query).lines().toArray(String[]::new);
        assertEquals(12, mine[0].split(",", -1).length);
        assertEquals(12, mine[1].split(",", -1).length);
        assertEquals("0.00", mine[1].split(",", -1)[8]);
        assertEquals(18, team[0].split(",", -1).length);
        assertEquals(18, team[1].split(",", -1).length);
        assertEquals("0.00", team[1].split(",", -1)[14]);
    }

    @Test void carryForward() throws Exception {
        pay(1, "PERSONAL", 800, 11);
        pay(2, "PERSONAL", 100, 12);
        FundRepaymentItemDO item = new FundRepaymentItemDO();
        item.setId(5L); item.setPaymentId(1L); item.setAmount(BigDecimal.valueOf(300));
        when(mapper("repaymentItemMapper", FundRepaymentItemMapper.class).selectList(any())).thenReturn(List.of(item));
        for (String type : List.of(FundConstants.BIZ_REPAYMENT_REGISTERED, FundConstants.BIZ_REPAYMENT_CONFIRMED)) {
            FundLedgerDO event = new FundLedgerDO();
            event.setId(10L + ledger.size()); event.setBizType(type); event.setRepaymentItemId(5L);
            event.setAmount(item.getAmount()); event.setOperateTime(LocalDateTime.of(2026, 12, 5, 12, 0));
            ledger.add(event);
        }
        var rows = service.breakdown(query);
        assertEquals(2, rows.size());
        assertEquals("1", rows.get(1).get("key"));
        assertEquals("0.00", rows.get(1).get("amount"));
        assertEquals("500.00", rows.get(1).get("outstandingAmount"));
        assertEquals(1, rows.get(1).get("unsettledCount"));
        assertEquals("600.00", service.summary(query).get("teamOutstandingTotal"));
        assertEquals("100.00", rows.get(0).get("outstandingAmount"));
        query.put("agingBucket", "31-60");
        assertEquals("500.00", service.summary(query).get("teamOutstandingTotal"));
        assertEquals("1", service.breakdown(query).get(0).get("key"));
        assertEquals("0.00", service.summary(query).get("personalPaidTotal"));
    }
}
