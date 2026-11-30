package cn.foray.oa.server.service.migration.legacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * checksum 的冻结测试。
 *
 * <p>checksum 是迁移幂等的全部依据（docs/stage0-id-mapping.md §2）：它一变，重跑就把同一条记录
 * 判成 {@code checksum_drift}，整批数据要人再审一遍。而它又极脆——
 * 调一下序列化、换个 Map 实现、JS 端多加一个转义，算法就悄悄变了，且**不会报错**，
 * 只会在下一次迁移时把几百条记录标成漂移。
 *
 * <p>所以这里钉死四个**字面量**：
 * <ul>
 *   <li>{@code canonicalJson} 的确切字符串（多一个空格就算变）；</li>
 *   <li>它的 sha256 的确切十六进制串；</li>
 *   <li>同一份记录换个字段插入顺序，checksum 不变；</li>
 *   <li>字段值改一个字，checksum 必变。</li>
 * </ul>
 * 第四项是关键的反向验证：如果 digest 被写成常量、或者压根没把 fields 算进去，
 * 前三项都可能假绿，只有「改一个字必须变」能抓住。
 *
 * <p>期望值由 Python 的 {@code hashlib.sha256} 独立算出，与 {@code tests/test_migration_identity.py}
 * 里那条对账测试互相印证：Java 端与 Python 端算出来的必须是同一个数。
 */
class LegacyRecordChecksumTest {

    /** 一份包含转义、空单元格、列表与数字的记录，覆盖序列化的每一条分支。 */
    private static LegacyRecord sample() {
        Map<String, LegacyCell> fields = new LinkedHashMap<>();
        // 故意乱序插入，验证 canonicalJson 自己会按列名排序
        fields.put("名称", LegacyCell.text("张伟"));
        fields.put("备注", LegacyCell.text("含引号\"与反斜杠\\以及换行\n"));
        fields.put("附件", LegacyCell.list(List.of(
                LegacyCell.text("a.png"),
                LegacyCell.text("b.pdf"))));
        fields.put("空列", LegacyCell.empty());
        fields.put("人数", LegacyCell.text("12"));
        return new LegacyRecord("recSAMPLE01", fields, false, null);
    }

    @Test
    @DisplayName("canonicalJson 的字面量被钉死")
    void canonicalJsonIsFrozen() {
        // 列名顺序是 TreeMap 的 String 自然序（按 UTF-16 码元比较），
        // 不是拼音序，也不是手写字面量的直觉序——这点必须固定下来，否则中英文混排的表
        // 在不同写法下会算出不同 checksum。
        String expected = "{\"fields\":{\"人数\":\"12\",\"名称\":\"张伟\","
                + "\"备注\":\"含引号\\\"与反斜杠\\\\以及换行\\n\",\"空列\":null,"
                + "\"附件\":[\"a.png\",\"b.pdf\"]},"
                + "\"record_id\":\"recSAMPLE01\",\"invalid\":false}";
        assertEquals(expected, sample().canonicalJson());
    }

    @Test
    @DisplayName("sha256 的字面量与 Python hashlib 一致")
    void checksumMatchesIndependentPythonComputation() {
        // 这个值由 python3 -c 'hashlib.sha256(...)' 独立算出，见类注释。
        String expected = "86a80ed26ac24cbd5a426c2d897e39ad414de19d3f01fb8f178c8f2902285268";
        String canonical = sample().canonicalJson();
        assertEquals(expected, LegacyRecord.sha256(canonical),
                "checksum 与 Python 端算出的值不一致，说明序列化规则被改过");
    }

    @Test
    @DisplayName("字段插入顺序不影响 checksum")
    void fieldOrderDoesNotMatter() {
        Map<String, LegacyCell> reversed = new LinkedHashMap<>();
        List<String> keys = List.of("名称", "备注", "附件", "空列", "人数");
        for (int i = keys.size() - 1; i >= 0; i--) {
            reversed.put(keys.get(i), sample().cell(keys.get(i)));
        }
        LegacyRecord other = new LegacyRecord("recSAMPLE01", reversed, false, null);
        assertEquals(sample().checksum(), other.checksum());
    }

    @Test
    @DisplayName("改一个字段值，checksum 必变")
    void mutatingOneFieldChangesChecksum() {
        Map<String, LegacyCell> fields = LegacyRecord.fieldsOf(
                "名称", LegacyCell.text("张伟2"),
                "备注", LegacyCell.text("含引号\"与反斜杠\\以及换行\n"),
                "附件", LegacyCell.list(List.of(LegacyCell.text("a.png"), LegacyCell.text("b.pdf"))),
                "空列", LegacyCell.empty(),
                "人数", LegacyCell.text("12"));
        LegacyRecord changed = new LegacyRecord("recSAMPLE01", fields, false, null);
        assertNotEquals(sample().checksum(), changed.checksum(),
                "改了字段值 checksum 却没变，说明 fields 没被算进去");
    }

    @Test
    @DisplayName("checksum 是 64 位小写十六进制，可直接落 char(64)")
    void checksumHasColumnShape() {
        String checksum = sample().checksum();
        assertEquals(64, checksum.length());
        assertTrue(checksum.matches("[0-9a-f]{64}"), "必须是十六进制小写，与 DDL char(64) 对齐");
    }

    @Test
    @DisplayName("invalid 标记也参与 checksum")
    void invalidFlagIsPartOfChecksum() {
        assertNotEquals(sample().checksum(), sample().withInvalid("旧系统标记非法").checksum(),
                "一条记录从非法被修成合法时业务列可能没变，不算进 checksum 就会被漏掉");
    }
}