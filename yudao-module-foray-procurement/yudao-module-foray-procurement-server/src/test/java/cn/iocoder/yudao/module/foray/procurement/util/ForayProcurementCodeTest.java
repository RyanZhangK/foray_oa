package cn.iocoder.yudao.module.foray.procurement.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ForayProcurementCode} 单元测试（移植自旧门户 foray-module-procurement 同名测试）
 */
class ForayProcurementCodeTest {

    @Test
    void format() {
        assertEquals("2027-BZJ-0001", ForayProcurementCode.format("2027赛季", "标准件", 1));
        assertEquals("2026-DJ-0042", ForayProcurementCode.format("2026", "电机", 42));
        assertEquals("2028-XC-9999", ForayProcurementCode.format("2028赛季", "线材接插件", 9999));
        assertEquals("2027-QT-10000", ForayProcurementCode.format("2027赛季", "其他", 10000));
    }

    @Test
    void format_reject_illegal_seq() {
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.format("2027赛季", "标准件", 0));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.format("2027赛季", "标准件", -1));
        // 超过 6 位流水
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.format("2027赛季", "标准件", 1_000_000));
    }

    @Test
    void format_unknown_category_falls_back() {
        assertEquals("2027-QT-0001", ForayProcurementCode.format("2027赛季", "不存在的分类", 1));
        assertEquals("2027-QT-0002", ForayProcurementCode.format("2027赛季", null, 2));
    }

    @Test
    void seasonPart() {
        assertEquals("2027", ForayProcurementCode.seasonPart("2027赛季"));
        assertEquals("2027", ForayProcurementCode.seasonPart(" 2027 "));
        assertEquals("2027", ForayProcurementCode.seasonPart("2027"));
        assertEquals("2027春", ForayProcurementCode.seasonPart("2027春赛季"));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.seasonPart("赛季"));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.seasonPart(""));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.seasonPart(null));
    }

    @Test
    void parse() {
        assertEquals(7, ForayProcurementCode.parseSeq(" 2027-dz-0007 "));
        assertEquals("DZ", ForayProcurementCode.parseAbbr("2027-DZ-0007"));
        assertEquals("2027", ForayProcurementCode.parseSeason("2027-DZ-0007"));
        assertEquals("", ForayProcurementCode.parseAbbr("bad"));
        assertEquals("", ForayProcurementCode.parseSeason(null));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.parseSeq("2027-BZJ"));
        assertThrows(IllegalArgumentException.class, () -> ForayProcurementCode.parseSeq(null));
    }

    @Test
    void isValid() {
        assertTrue(ForayProcurementCode.isValid("2027-BZJ-0001"));
        assertTrue(ForayProcurementCode.isValid("2027-bzj-0001"));
        assertTrue(ForayProcurementCode.isValid("2027-QT-10000"));
        for (String bad : new String[]{"", "2027-BZJ", "2027-0001", "BZJ-2027-0001", "2027-BZJ-001",
                "2027_BZJ_0001", null}) {
            assertFalse(ForayProcurementCode.isValid(bad), String.valueOf(bad));
        }
    }

    @Test
    void sameCode() {
        assertTrue(ForayProcurementCode.sameCode("2027-BZJ-0001", " 2027-bzj-0001 "));
        assertFalse(ForayProcurementCode.sameCode("2027-BZJ-0001", "2027-BZJ-0002"));
        assertFalse(ForayProcurementCode.sameCode(null, "2027-BZJ-0001"));
        assertTrue(ForayProcurementCode.sameCode(null, null));
    }

    @Test
    void abbrOf_matches_category_enum() {
        assertEquals(ForayProcurementCategoryEnum.abbrOf("电机"), ForayProcurementCode.abbrOf("电机"));
        assertEquals(ForayProcurementCategoryEnum.FALLBACK_ABBR, ForayProcurementCode.abbrOf("未知"));
    }

}