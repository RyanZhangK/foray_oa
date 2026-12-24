package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 资金基础口径单测：金额两位、Q/A_eff 相关工具、凭证编号、幂等摘要、权限码集合。 */
class FundSupportTest {

    @Test
    void money_scale_and_rounding() {
        assertEquals("0.00", FundSupport.money(null));
        assertEquals("0.00", FundSupport.money(FundSupport.maxZero(new BigDecimal("-0.01"))));
        assertEquals("12.50", FundSupport.money(new BigDecimal("12.5")));
        assertEquals("3.35", FundSupport.money(new BigDecimal("3.345")));
    }

    @Test
    void maxZero_clamps_negative() {
        assertEquals(0, FundSupport.maxZero(new BigDecimal("-1")).compareTo(BigDecimal.ZERO));
        assertEquals(new BigDecimal("2.00"), FundSupport.maxZero(new BigDecimal("2.00")));
    }

    @Test
    void hash_is_deterministic_and_payload_sensitive() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("b", 2); a.put("a", "x");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("b", 2); b.put("a", "x");
        assertEquals(FundSupport.hash(a), FundSupport.hash(b), "同 payload 摘要稳定");
        Map<String, Object> c = new LinkedHashMap<>(a); c.put("b", 3);
        assertNotEquals(FundSupport.hash(a), FundSupport.hash(c), "payload 变化摘要变化");
    }

    @Test
    void voucherIds_round_trip() {
        FundSupport support = new FundSupport();
        String csv = support.voucherIdsCsv(Arrays.asList(1L, 2L, 3L));
        assertEquals("1,2,3", csv);
        assertEquals(Arrays.asList(1L, 2L, 3L), support.voucherIds(csv));
        assertTrue(support.voucherIds(null).isEmpty());
    }

    @Test
    void permission_codes_cover_25730_to_25753_contract() {
        assertEquals("foray:procurement:payment:register", FundConstants.PERM_PAYMENT_REGISTER);
        assertEquals("foray:procurement:purchase:cancel", FundConstants.PERM_PURCHASE_CANCEL);
        assertEquals("foray:procurement:receivable:return:create", FundConstants.PERM_RECEIVABLE_RETURN_CREATE);
        assertEquals("foray:procurement:receivable:return:confirm", FundConstants.PERM_RECEIVABLE_RETURN_CONFIRM);
        assertEquals("foray:procurement:receivable:return:void", FundConstants.PERM_RECEIVABLE_RETURN_VOID);
        assertEquals("foray:procurement:receivable:return:query", FundConstants.PERM_RECEIVABLE_RETURN_QUERY);
        assertEquals("foray:procurement:purchaser:designate", FundConstants.PERM_PURCHASER_DESIGNATE);
        assertEquals(25701L, FundConstants.ROLE_FINANCE);
    }

    @Test
    void ledger_biz_types_match_contract() {
        assertEquals("PURCHASE_REGISTERED", FundConstants.BIZ_PURCHASE_REGISTERED);
        assertEquals("REVERSAL", FundConstants.BIZ_REVERSAL);
        assertEquals("RECEIVABLE_RETURN_CONFIRMED", FundConstants.BIZ_RECEIVABLE_RETURN_CONFIRMED);
    }
}
