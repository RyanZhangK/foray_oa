package cn.foray.oa.module.procurement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采购金额：总价 = 单价 × 数量。
 *
 * <p>重点不在乘法本身，而在三件「不写测试就会出错」的事：
 * 空值语义（空单价不等于 0 元）、两位小数 HALF_UP 的确定性、以及溢出时的显式失败。
 */
@DisplayName("ForayProcurementAmount - 总价与精度")
class ForayProcurementAmountTest {

    @Test
    @DisplayName("基本乘法：单价 × 数量，保留两位小数")
    void totalIsUnitPriceTimesQuantity() {
        assertEquals(new BigDecimal("37.50"), ForayProcurementAmount.total(new BigDecimal("12.50"), new BigDecimal("3")));
        assertEquals(new BigDecimal("12.50"), ForayProcurementAmount.total(new BigDecimal("12.50"), null),
                "数量为空按 1 算");
        assertEquals(new BigDecimal("25.00"), ForayProcurementAmount.total("25", ""));
    }

    @Test
    @DisplayName("空单价 → 空总价（还没询价，不是 0 元）")
    void nullUnitPriceGivesNullTotal() {
        assertNull(ForayProcurementAmount.total((BigDecimal) null, new BigDecimal("3")));
        assertNull(ForayProcurementAmount.total("", "3"));
    }

    @Test
    @DisplayName("小数收敛用 HALF_UP，结果与数据库 decimal(12,2) 一致")
    void roundingIsHalfUp() {
        // 1.111 × 3 = 3.333，第三位是 3，向下舍，两种舍入模式结果相同
        assertEquals(new BigDecimal("3.33"), ForayProcurementAmount.total(new BigDecimal("1.111"), new BigDecimal("3")));
        // 0.045 → 0.05 只在 HALF_UP 下成立（HALF_EVEN 得 0.04），这条是区分舍入模式的锚点
        assertEquals(new BigDecimal("0.05"), ForayProcurementAmount.decimal("0.045"));
        // 1.115 × 3 = 3.345 → (1.115 先按 2 位归成 1.12) × 3 = 3.36；
        // 这里记录的是「先归一再相乘」的既有口径：单价本身也只可能有两位小数（列是 decimal(12,2)）
        assertEquals(new BigDecimal("3.36"), ForayProcurementAmount.total("1.115", "3"));
        assertEquals(new BigDecimal("0.45"), ForayProcurementAmount.total(new BigDecimal("0.15"), new BigDecimal("3")));
        assertEquals(new BigDecimal("2.00"), ForayProcurementAmount.decimal("1.995"));
        assertEquals(2, ForayProcurementAmount.total(new BigDecimal("0.665"), new BigDecimal("3")).scale());
    }

    @Test
    @DisplayName("负数与非数字被拒")
    void negativeAndGarbageRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("-1"), BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(BigDecimal.ONE, new BigDecimal("-2")));
        assertThrows(NumberFormatException.class, () -> ForayProcurementAmount.total("abc", "1"));
    }

    @Test
    @DisplayName("溢出 decimal(12,2) 时抛错，不静默截断")
    void overflowThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("9999999999.99"), new BigDecimal("2")));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("10000000000"), BigDecimal.ONE));
        assertTrue(ForayProcurementAmount.overflows(new BigDecimal("10000000000")));
        assertTrue(!ForayProcurementAmount.overflows(new BigDecimal("9999999999.99")));
    }

    @Test
    @DisplayName("展示与求和口径：两份空值加一份非空不炸")
    void displayAndSum() {
        assertEquals("", ForayProcurementAmount.display(null));
        assertEquals("12.50", ForayProcurementAmount.display(new BigDecimal("12.5")));
        assertEquals(new BigDecimal("30.00"),
                ForayProcurementAmount.plus(new BigDecimal("10.00"), new BigDecimal("20.00")));
        assertEquals(new BigDecimal("10.00"), ForayProcurementAmount.plus(null, new BigDecimal("10.00")));
        assertTrue(ForayProcurementAmount.isZeroOrNull(null));
        assertTrue(!ForayProcurementAmount.isZeroOrNull(BigDecimal.ONE));
    }

    @Test
    @DisplayName("标度不同但数值相同视为相等（1 与 1.00）")
    void sameAmountIgnoresScale() {
        assertTrue(ForayProcurementAmount.sameAmount(BigDecimal.ONE, new BigDecimal("1.00")));
        assertTrue(!ForayProcurementAmount.sameAmount(BigDecimal.ONE, new BigDecimal("1.01")));
    }

}