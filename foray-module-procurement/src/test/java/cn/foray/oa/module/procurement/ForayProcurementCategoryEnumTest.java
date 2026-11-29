package cn.foray.oa.module.procurement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 一级分类与编号缩写口径。
 *
 * <p>钉住的是旧门户 {@code app/portal/api.py::_PROC_CODE_PREFIX} 的实测值——
 * 缩写一旦漂移，历史采购单号就和分类对不上，且这种错误在单测之外几乎发现不了。
 */
@DisplayName("ForayProcurementCategoryEnum - 分类与缩写")
class ForayProcurementCategoryEnumTest {

    @Test
    @DisplayName("七个一级分类的顺序与旧门户下拉一致")
    void namesKeepLegacyOrder() {
        assertEquals(
                List.of("电机", "标准件", "加工件", "电子元器件", "线材接插件", "工具耗材", "其他"),
                ForayProcurementCategoryEnum.names());
    }

    @Test
    @DisplayName("缩写与旧门户 _PROC_CODE_PREFIX 逐项一致")
    void abbreviationsMatchLegacyPortal() {
        assertEquals("DJ", ForayProcurementCategoryEnum.abbrOf("电机"));
        assertEquals("BZJ", ForayProcurementCategoryEnum.abbrOf("标准件"));
        assertEquals("JGJ", ForayProcurementCategoryEnum.abbrOf("加工件"));
        assertEquals("DZ", ForayProcurementCategoryEnum.abbrOf("电子元器件"));
        assertEquals("XC", ForayProcurementCategoryEnum.abbrOf("线材接插件"));
        assertEquals("GJ", ForayProcurementCategoryEnum.abbrOf("工具耗材"));
        assertEquals("QT", ForayProcurementCategoryEnum.abbrOf("其他"));
    }

    @Test
    @DisplayName("未知分类退化为 QT，但 of() 仍然返回 null，兜底不等于校验")
    void unknownCategoryFallsBackWithoutHidingValidation() {
        assertEquals("QT", ForayProcurementCategoryEnum.abbrOf("不存在的分类"));
        assertEquals("QT", ForayProcurementCategoryEnum.abbrOf(null));
        assertNull(ForayProcurementCategoryEnum.of("不存在的分类"));
        assertNull(ForayProcurementCategoryEnum.of(null));
    }

    @Test
    @DisplayName("of() 容忍首尾空格，便于从表格导入时直接比对")
    void ofTrimsWhitespace() {
        assertEquals(ForayProcurementCategoryEnum.STANDARD_PART, ForayProcurementCategoryEnum.of("  标准件 "));
    }

    @Test
    @DisplayName("每个分类的缩写都是 2~3 位大写字母，且互不重复")
    void abbreviationsAreDistinctUppercaseLetters() {
        for (ForayProcurementCategoryEnum item : ForayProcurementCategoryEnum.values()) {
            assertTrue(item.getAbbr().matches("^[A-Z]{2,3}$"), item.getAbbr() + " 不是 2~3 位大写字母");
        }
        long distinct = ForayProcurementCategoryEnum.names().stream()
                .map(ForayProcurementCategoryEnum::abbrOf)
                .distinct()
                .count();
        assertEquals(ForayProcurementCategoryEnum.values().length, distinct, "缩写出现重复");
    }

}