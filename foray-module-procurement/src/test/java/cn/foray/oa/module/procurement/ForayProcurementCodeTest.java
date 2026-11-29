package cn.foray.oa.module.procurement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采购编号拼装与解析。
 *
 * <p>编号是对外主键（单据、报销、对账都引它），因此这里钉三件事：
 * 格式、流水补零、以及「非法输入必须抛错而不是静默给出 0」。
 */
@DisplayName("ForayProcurementCode - 编号拼装与解析")
class ForayProcurementCodeTest {

    @Test
    @DisplayName("标准编号：赛季-分类缩写-四位流水")
    void formatUsesSeasonAbbrAndFourDigits() {
        assertEquals("2027-BZJ-0001", ForayProcurementCode.format("2027赛季", "标准件", 1));
        assertEquals("2026-DJ-0042", ForayProcurementCode.format("2026", "电机", 42));
        assertEquals("2028-XC-9999", ForayProcurementCode.format("2028赛季", "线材接插件", 9999));
    }

    @Test
    @DisplayName("流水超过 9999 时变长而不是回绕")
    void sequenceBeyondFourDigitsGrowsInsteadOfWrapping() {
        assertEquals("2027-QT-10000", ForayProcurementCode.format("2027赛季", "其他", 10000));
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementCode.format("2027赛季", "其他", 1_000_000));
    }

    @Test
    @DisplayName("流水必须从 1 开始")
    void sequenceMustStartAtOne() {
        assertThrows(IllegalArgumentException.class,
                () -> ForayProcurementCode.format("2027赛季", "其他", 0));
    }

    @Test
    @DisplayName("未知分类退化 QT，但编号本身仍合法")
    void unknownCategoryUsesFallbackAbbr() {
        assertEquals("2027-QT-0001", ForayProcurementCode.format("2027赛季", "不存在的分类", 1));
    }

    @Test
    @DisplayName("赛季去后缀并且大写")
    void seasonPartNormalizes() {
        assertEquals("2027", ForayProcurementCode.seasonPart("2027赛季"));
        assertEquals("2027", ForayProcurementCode.seasonPart(" 2027 "));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.seasonPart("赛季"));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.seasonPart(null));
    }

    @Test
    @DisplayName("解析：三段拆分与大小写归一")
    void parseRoundTrip() {
        String code = ForayProcurementCode.format("2027赛季", "电子元器件", 7);
        assertEquals("2027-DZ-0007", code);
        assertEquals(7, ForayProcurementCode.parseSeq(code));
        assertEquals("DZ", ForayProcurementCode.parseAbbr(code));
        assertEquals("2027", ForayProcurementCode.parseSeason(code));
        assertEquals(7, ForayProcurementCode.parseSeq(" 2027-dz-0007 "));
    }

    @Test
    @DisplayName("非法编号必须抛错，不能返回 0")
    void invalidCodesThrow() {
        for (String bad : new String[]{"", "2027-BZJ", "2027-0001", "BZJ-2027-0001", "2027-BZJ-001", "2027_BZJ_0001"}) {
            assertFalse(ForayProcurementCode.isValid(bad), bad + " 不应被判为合法");
            assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.parseSeq(bad),
                    bad + " 解析流水号必须抛错");
        }
    }

    @Test
    @DisplayName("同号判定忽略大小写与首尾空格")
    void sameCodeIgnoresCaseAndWhitespace() {
        assertTrue(ForayProcurementCode.sameCode("2027-BZJ-0001", " 2027-bzj-0001 "));
        assertFalse(ForayProcurementCode.sameCode("2027-BZJ-0001", "2027-BZJ-0002"));
    }

}