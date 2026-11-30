package cn.foray.oa.module.procurement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
    }

    @Test
    @DisplayName("空单价 → 空总价（还没询价，不是 0 元）")
    void nullUnitPriceGivesNullTotal() {
        assertNull(ForayProcurementAmount.total((BigDecimal) null, new BigDecimal("3")));
    }

    @Test
    @DisplayName("小数收敛用 HALF_UP，结果与数据库 decimal(12,2) 一致")
    void roundingIsHalfUp() {
        // 1.111 × 3 = 3.333，第三位是 3，向下舍，两种舍入模式结果相同
        assertEquals(new BigDecimal("3.33"), ForayProcurementAmount.total(new BigDecimal("1.111"), new BigDecimal("3")));
        // 1.115 × 3 = 3.345；HALF_UP 得 3.35、HALF_EVEN 得 3.34——这条区分舍入模式的锚点
        assertEquals(new BigDecimal("3.35"), ForayProcurementAmount.total(new BigDecimal("1.115"), new BigDecimal("3")));
        assertEquals(new BigDecimal("0.45"), ForayProcurementAmount.total(new BigDecimal("0.15"), new BigDecimal("3")));
        assertEquals(2, ForayProcurementAmount.total(new BigDecimal("0.665"), new BigDecimal("3")).scale());
    }

    @Test
    @DisplayName("负数被拒")
    void negativeRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("-1"), BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(BigDecimal.ONE, new BigDecimal("-2")));
    }

    @Test
    @DisplayName("溢出 decimal(12,2) 时抛错，不静默截断")
    void overflowThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("9999999999.99"), new BigDecimal("2")));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementAmount.total(new BigDecimal("10000000000"), BigDecimal.ONE));
    }

}