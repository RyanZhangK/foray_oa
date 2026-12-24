package cn.iocoder.yudao.module.foray.procurement.service.fund;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 支付行主状态（primary）口径：只由当前余额分量决定，顺序与 A1 §4.2 一致；
 * reversed 仅原支付全额冲销 A_eff=0，且 disputed 只在有冻结份额时压过 pending_confirm。
 */
class FundPurchaseStatusTest {

    private final FundPurchaseService service = new FundPurchaseService();
    private static final BigDecimal Z = BigDecimal.ZERO;

    @Test
    void reversed_only_when_effective_amount_zero() {
        assertEquals("reversed", service.primaryStatus(Z, Z, Z, Z, Z, Z, Z, Z, Z));
        assertEquals("receivable", service.primaryStatus(new BigDecimal("10"), Z, new BigDecimal("4"), Z, Z, Z, new BigDecimal("4"), Z, Z));
    }

    @Test
    void objected_outranks_pending_confirm_but_not_receivable() {
        assertEquals("objected", service.primaryStatus(new BigDecimal("10"), Z, Z, Z, new BigDecimal("10"), Z, Z, new BigDecimal("10"), new BigDecimal("3")));
        assertEquals("receivable", service.primaryStatus(new BigDecimal("10"), Z, new BigDecimal("4"), Z, new BigDecimal("6"), Z, new BigDecimal("4"), Z, new BigDecimal("3")));
    }

    @Test
    void pending_confirm_partial_pending_return_settled() {
        // 确认 0、U=10、无应收 → pending_return（尚未确认）
        assertEquals("pending_return", service.primaryStatus(new BigDecimal("10"), Z, Z, Z, new BigDecimal("10"), Z, Z, Z, Z));
        // 确认 4、U=6 → partial
        assertEquals("partial", service.primaryStatus(new BigDecimal("10"), Z, new BigDecimal("4"), Z, new BigDecimal("6"), Z, Z, Z, Z));
        // 全部确认且无应收/无未结 → settled
        assertEquals("settled", service.primaryStatus(new BigDecimal("10"), Z, new BigDecimal("10"), Z, Z, Z, Z, Z, Z));
    }

    @Test
    void conflict_freezes_pending_share() {
        // F=5、U=3 → 待确认 3、冲突 2；有未确认份额时主状态为 pending_confirm（无冻结异议）
        assertEquals("pending_confirm", service.primaryStatus(new BigDecimal("5"), Z, Z, Z, new BigDecimal("3"), new BigDecimal("2"), Z, new BigDecimal("5"), Z));
    }
}
