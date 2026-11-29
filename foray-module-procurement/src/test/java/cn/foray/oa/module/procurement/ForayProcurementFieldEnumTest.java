package cn.foray.oa.module.procurement;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 采购字段权限口径：谁是组员可写、谁只有组长能改。
 *
 * <p>旧门户把「组长批复」写成唯一受限列，这套测试把那条结论固化成可执行断言：
 * 一旦有人把 {@code leader_approval} 加进可写集合，这里立刻红。
 */
@DisplayName("ForayProcurementFieldEnum - 可写集合边界")
class ForayProcurementFieldEnumTest {

    @Test
    @DisplayName("组员可写集合与旧门户 _MEMBER_PROCUREMENT_FIELDS 逐项一致")
    void memberWritableColumnsMatchLegacyAllowList() {
        Set<String> expected = Set.of(
                "name", "groups", "purchase_link", "purpose", "purchased", "season",
                "category1", "category2", "code", "purchase_date", "unit_price", "quantity",
                "purchaser_user_id", "invoice_done", "attachments", "invoice_files");
        assertEquals(expected, ForayProcurementFieldEnum.memberWritableColumns());
    }

    @Test
    @DisplayName("组长批复是唯一组长独享列")
    void leaderApprovalIsTheOnlyLeaderOnlyColumn() {
        List<String> leaderOnly = ForayProcurementFieldEnum.leaderOnlyFields().stream()
                .map(ForayProcurementFieldEnum::getColumn)
                .toList();
        assertEquals(List.of("leader_approval", "total_price"), leaderOnly);
        assertTrue(ForayProcurementFieldEnum.isLeaderOnly("leader_approval"));
        assertFalse(ForayProcurementFieldEnum.isLeaderOnly("name"));
    }

    @Test
    @DisplayName("总价不在任何可写集合里：只由服务端计算")
    void totalPriceIsNeverWritable() {
        assertFalse(ForayProcurementFieldEnum.memberWritableColumns().contains("total_price"));
        assertTrue(ForayProcurementFieldEnum.isLeaderOnly("total_price"),
                "总价既不是组员可写、也不是组长可写，必须由服务端算");
    }

    @Test
    @DisplayName("未知列名不做兜底：isLeaderOnly 返回 false，调用方必须自己判空")
    void unknownColumnReturnsFalse() {
        assertFalse(ForayProcurementFieldEnum.isLeaderOnly("nope"));
        assertEquals(null, ForayProcurementFieldEnum.ofColumn("nope"));
    }

    @Test
    @DisplayName("附件 kind 常量与迁移文档一致：1 图片补充 / 2 发票")
    void fileKindsMatchMigrationDoc() {
        assertEquals(1, ForayProcurementFieldEnum.FILE_KIND_ATTACHMENT);
        assertEquals(2, ForayProcurementFieldEnum.FILE_KIND_INVOICE);
        assertTrue(ForayProcurementFieldEnum.INVOICE_EXTRA_EXTENSIONS.contains("pdf"),
                "发票文件允许 pdf，图片在通用白名单里");
    }

}