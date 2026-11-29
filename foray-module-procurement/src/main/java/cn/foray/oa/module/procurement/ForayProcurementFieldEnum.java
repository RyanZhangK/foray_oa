package cn.foray.oa.module.procurement;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 采购单的字段口径：组员可写集合、组长独享集合、发票附件类型。
 *
 * <p>旧门户把「谁能改哪一列」写成了两个常量（{@code app/portal/api.py}）：
 * <pre>
 * _MEMBER_PROCUREMENT_FIELDS = {name, groups, link, purpose, purchased, season,
 *                               category1, category2, code, purchase_date,
 *                               unit_price, quantity, purchaser, invoice_done}
 * </pre>
 * {@code leader_approval} 是**唯一**受限列。那套白名单的问题在于「列名是字符串」，
 * 改列名时不会有人发现白名单漏改；这里改成枚举，编译期就能对齐。
 *
 * <p>两个刻意的判断：
 * <ol>
 *   <li>{@code code} 出现在组员可写集合里，但服务端只接受「创建时不传（自动取号）」与
 *       「编辑时传原值」两种情况，不允许成员改写已生成的编号——编号是对外主键，
 *       可改就等于可伪造成别的采购单；</li>
 *   <li>{@code total_price} 不在任何可写集合里：它是 {@code unit_price * quantity} 的快照，
 *       只能由服务端算，见 {@link ForayProcurementAmount}。</li>
 * </ol>
 */
@Getter
@AllArgsConstructor
public enum ForayProcurementFieldEnum {

    NAME("name", "采购物资名称", true),

    GROUPS("groups", "申请组别", true),

    PURCHASE_LINK("purchase_link", "购物链接", true),

    PURPOSE("purpose", "用途说明", true),

    ATTACHMENTS("attachments", "图片补充", true),

    INVOICE_FILES("invoice_files", "发票文件", true),

    LEADER_APPROVAL("leader_approval", "组长批复", false),

    PURCHASED("purchased", "已采购", true),

    INVOICE_DONE("invoice_done", "发票已开", true),

    SEASON("season", "赛季", true),

    CATEGORY1("category1", "一级分类", true),

    CATEGORY2("category2", "二级分类", true),

    CODE("code", "采购编号", true),

    PURCHASE_DATE("purchase_date", "采购日期", true),

    UNIT_PRICE("unit_price", "单价", true),

    QUANTITY("quantity", "数量", true),

    TOTAL_PRICE("total_price", "总价（服务端计算）", false),

    PURCHASER("purchaser_user_id", "采购人", true);

    /**
     * 附件子表的 kind 取值：1 图片补充，2 发票文件。
     */
    public static final int FILE_KIND_ATTACHMENT = 1;
    public static final int FILE_KIND_INVOICE = 2;

    /**
     * 发票文件额外允许的类型（图片已在通用白名单里）。
     */
    public static final Set<String> INVOICE_EXTRA_EXTENSIONS = Set.of("pdf");

    private final String column;

    private final String label;

    /**
     * 是否为普通组员可写。组长在「可写」之上还能写 {@link #LEADER_APPROVAL}。
     */
    private final boolean memberWritable;

    /**
     * 组员可写集合，顺序与旧门户白名单一致（便于与旧文档逐项对照）。
     */
    public static List<ForayProcurementFieldEnum> memberWritableFields() {
        return Arrays.stream(values()).filter(ForayProcurementFieldEnum::isMemberWritable).toList();
    }

    /**
     * 组长在组员之上额外可写的列，目前只有「组长批复」。
     */
    public static List<ForayProcurementFieldEnum> leaderOnlyFields() {
        return Arrays.stream(values()).filter(item -> !item.memberWritable).toList();
    }

    /**
     * 组员可写列名集合。
     */
    public static Set<String> memberWritableColumns() {
        Set<String> columns = new LinkedHashSet<>();
        memberWritableFields().forEach(item -> columns.add(item.column));
        return columns;
    }

    public static ForayProcurementFieldEnum ofColumn(String column) {
        if (column == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(item -> item.column.equals(column))
                .findFirst()
                .orElse(null);
    }

    /**
     * 判断某列是否只有组长可写。
     */
    public static boolean isLeaderOnly(String column) {
        ForayProcurementFieldEnum field = ofColumn(column);
        return field != null && !field.isMemberWritable();
    }

}