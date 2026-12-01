package cn.iocoder.yudao.module.foray.procurement.util;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ForayProcurementCategoryEnum} 单元测试（移植自旧门户 foray-module-procurement 同名测试）
 */
class ForayProcurementCategoryEnumTest {

    @Test
    void names_keep_declared_order() {
        assertEquals(List.of("电机", "标准件", "加工件", "电子元器件", "线材接插件", "工具耗材", "其他"),
                ForayProcurementCategoryEnum.names());
    }

    @Test
    void abbr_shape() {
        Set<String> abbrs = new HashSet<>();
        for (ForayProcurementCategoryEnum item : ForayProcurementCategoryEnum.values()) {
            assertNotNull(item.getAbbr());
            assertTrue(item.getAbbr().matches("^[A-Z]{2,3}$"), item.getAbbr());
            assertTrue(abbrs.add(item.getAbbr()), "缩写重复：" + item.getAbbr());
        }
    }

    @Test
    void abbrOf() {
        assertEquals("DJ", ForayProcurementCategoryEnum.abbrOf("电机"));
        assertEquals("BZJ", ForayProcurementCategoryEnum.abbrOf(" 标准件 "));
        assertEquals("JGJ", ForayProcurementCategoryEnum.abbrOf("加工件"));
        assertEquals("DZ", ForayProcurementCategoryEnum.abbrOf("电子元器件"));
        assertEquals("XC", ForayProcurementCategoryEnum.abbrOf("线材接插件"));
        assertEquals("GJ", ForayProcurementCategoryEnum.abbrOf("工具耗材"));
        assertEquals("QT", ForayProcurementCategoryEnum.abbrOf("其他"));
        // 未知与 null 都退化为 QT
        assertEquals(ForayProcurementCategoryEnum.FALLBACK_ABBR, ForayProcurementCategoryEnum.abbrOf("不存在的分类"));
        assertEquals(ForayProcurementCategoryEnum.FALLBACK_ABBR, ForayProcurementCategoryEnum.abbrOf(null));
    }

    @Test
    void of() {
        assertSame(ForayProcurementCategoryEnum.MOTOR, ForayProcurementCategoryEnum.of("电机"));
        assertSame(ForayProcurementCategoryEnum.OTHER, ForayProcurementCategoryEnum.of("其他"));
        assertNull(ForayProcurementCategoryEnum.of("电机x"));
        assertNull(ForayProcurementCategoryEnum.of(null));
    }

}