package cn.iocoder.yudao.module.foray.procurement.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ForayProcurementAmount} 单元测试（移植自旧门户 foray-module-procurement 同名测试，补充金额篡改相关用例）
 */
class ForayProcurementAmountTest {

    @Test
    void total_normal() {
        assertEquals(new BigDecimal("37.50"), ForayProcurementAmount.total(new BigDecimal("12.50"), new BigDecimal("3")));
        // 数量为空按 1 处理
        assertEquals(new BigDecimal("12.50"), ForayProcurementAmount.total(new BigDecimal("12.50"), null));
        // 单价为空 → null（明细允许暂不定价）
        assertNull(ForayProcurementAmount.total(null, new BigDecimal("3")));
    }

    @Test
    void total_rounding() {
        assertEquals(new BigDecimal("3.33"), ForayProcurementAmount.total(new BigDecimal("1.111"), new BigDecimal("3")));
        // HALF_UP 锚点：1.115 × 3 = 3.345 → 3.35
        assertEquals(new BigDecimal("3.35"), ForayProcurementAmount.total(new BigDecimal("1.115"), new BigDecimal("3")));
        assertEquals(new BigDecimal("0.45"), ForayProcurementAmount.total(new BigDecimal("0.15"), new BigDecimal("3")));
        assertEquals(2, ForayProcurementAmount.total(new BigDecimal("10"), new BigDecimal("1.0000")).scale());
    }

    @Test
    void total_reject_negative() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("-1"), BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(BigDecimal.ONE, new BigDecimal("-1")));
    }

    @Test
    void total_reject_overflow() {
        BigDecimal big = new BigDecimal("9999999999999999.99");
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(big, new BigDecimal("2")));
        // 单价本身超上限
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("10000000000000000.00"), BigDecimal.ONE));
    }

    @Test
    void itemAmount_same_as_total() {
        assertEquals(ForayProcurementAmount.total(new BigDecimal("9.99"), new BigDecimal("2.5")),
                ForayProcurementAmount.itemAmount(new BigDecimal("9.99"), new BigDecimal("2.5")));
    }

    @Test
    void sumTotal_ignores_null_and_scales() {
        assertEquals(new BigDecimal("0.00"), ForayProcurementAmount.sumTotal());
        assertEquals(new BigDecimal("0.00"), ForayProcurementAmount.sumTotal((BigDecimal[]) null));
        assertEquals(new BigDecimal("30.00"),
                ForayProcurementAmount.sumTotal(new BigDecimal("10"), null, new BigDecimal("20")));
        assertEquals(new BigDecimal("0.30"),
                ForayProcurementAmount.sumTotal(new BigDecimal("0.10"), new BigDecimal("0.20")));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.sumTotal(ForayProcurementAmount.MAX_TOTAL, BigDecimal.ONE));
    }

    @Test
    void priceScale() {
        assertEquals(new BigDecimal("0.00"), ForayProcurementAmount.priceScale(null));
        assertEquals(new BigDecimal("1.24"), ForayProcurementAmount.priceScale(new BigDecimal("1.235")));
    }

    @Test
    void checkQuantity() {
        assertEquals(BigDecimal.ONE, ForayProcurementAmount.checkQuantity(null, false));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementAmount.checkQuantity(null, true));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.checkQuantity(new BigDecimal("-0.0001"), true));
        // 4 位小数合法，5 位非法
        assertEquals(new BigDecimal("1.2345"), ForayProcurementAmount.checkQuantity(new BigDecimal("1.2345"), true));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.checkQuantity(new BigDecimal("1.23456"), true));
        // 尾随 0 不算精度超限
        assertEquals(new BigDecimal("1.20000"), ForayProcurementAmount.checkQuantity(new BigDecimal("1.20000"), true));
        // 上限
        assertEquals(ForayProcurementAmount.MAX_QUANTITY,
                ForayProcurementAmount.checkQuantity(ForayProcurementAmount.MAX_QUANTITY, true));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.checkQuantity(new BigDecimal("100000000000000"), true));
    }

    @Test
    void constants_aligned_with_column_definition() {
        // decimal(18,2)：整数部分 16 位 + 小数点 + 2 位小数 = 19 个字符
        assertEquals(19, ForayProcurementAmount.MAX_TOTAL.toPlainString().length());
        assertEquals("9999999999999999.99", ForayProcurementAmount.MAX_TOTAL.toPlainString());
        assertEquals(2, ForayProcurementAmount.MAX_TOTAL.scale());
        assertEquals(4, ForayProcurementAmount.MAX_QUANTITY_SCALE);
        assertTrue(ForayProcurementAmount.MAX_QUANTITY.compareTo(BigDecimal.ZERO) > 0);
    }

}