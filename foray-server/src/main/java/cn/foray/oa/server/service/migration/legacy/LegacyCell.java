package cn.foray.oa.server.service.migration.legacy;

import java.util.List;
import java.util.Map;

/**
 * 旧飞书 Base 的一个单元格（一次「原样读出来」的结果）。
 *
 * <p>为什么不用 {@code Object} 直接装：旧导出里同一列在不同记录上可能是完全不同的形状
 * ——文本、数字、毫秒时间戳、选项名、人员数组 {@code [{id,name}]}、关联数组
 * {@code [{table_id,record_ids}]}、附件数组 {@code [{name,url,file_token}]}，
 * 甚至空串与 null 混用。若迁移器直接用 {@code (String) cell} 强转，
 * 一个脏单元格就会让整批抛 ClassCastException，而且**抛在哪一行、原来长什么样**都丢了。
 *
 * <p>所以这里保留三种基本形状 + 一个「原文本」兜底，换算规则全部收敛在
 * {@link cn.foray.oa.server.service.migration.ForayLegacyFieldReader}：
 * <ul>
 *   <li>{@link Kind#TEXT}：字符串 / 数字 / 布尔 / 时间戳都能当文本读；</li>
 *   <li>{@link Kind#LIST}：人员、关联、附件、多选；</li>
 *   <li>{@link Kind#MAP}：单对象（个别旧导出把人员写成对象而不是数组）。</li>
 * </ul>
 *
 * <p>{@link #invalid} 对应旧 Base 的 {@code _invalid} 标记：记录没通过旧系统自己的校验。
 * 这类记录<strong>不丢弃</strong>，落库后登记 {@code data_issue} 进人工确认清单
 * （docs/stage0-field-mapping.md §0.1）。
 */
public final class LegacyCell {

    public enum Kind {
        TEXT,
        LIST,
        MAP,
        EMPTY
    }

    private static final LegacyCell EMPTY_CELL = new LegacyCell(Kind.EMPTY, "", List.of(), Map.of());

    private final Kind kind;

    /**
     * 原样文本：字符串直接是它，数字/布尔是 {@code toString()}，
     * 列表与对象则是规范化 JSON（排查脏数据时唯一可读的来源）。
     */
    private final String rawText;

    private final List<LegacyCell> list;

    private final Map<String, LegacyCell> map;

    private LegacyCell(Kind kind, String rawText, List<LegacyCell> list, Map<String, LegacyCell> map) {
        this.kind = kind;
        this.rawText = rawText;
        this.list = list;
        this.map = map;
    }

    public static LegacyCell empty() {
        return EMPTY_CELL;
    }

    public static LegacyCell text(String text) {
        if (text == null) {
            return empty();
        }
        return new LegacyCell(Kind.TEXT, text, List.of(), Map.of());
    }

    public static LegacyCell list(List<LegacyCell> items) {
        if (items == null || items.isEmpty()) {
            return empty();
        }
        return new LegacyCell(Kind.LIST, LegacyCellJson.writeRawList(items), List.copyOf(items), Map.of());
    }

    public static LegacyCell map(Map<String, LegacyCell> entries) {
        if (entries == null || entries.isEmpty()) {
            return empty();
        }
        return new LegacyCell(Kind.MAP, LegacyCellJson.writeRawMap(entries), List.of(), Map.copyOf(entries));
    }

    public Kind getKind() {
        return kind;
    }

    public String getRawText() {
        return rawText;
    }

    public List<LegacyCell> getList() {
        return list;
    }

    public Map<String, LegacyCell> getMap() {
        return map;
    }

    /**
     * 是否「空」：空串、纯空白、空列表都算空。
     *
     * <p>注意 {@code "0"} 不是空——数字 0 与「没填」在旧导出里是两回事，
     * 把 0 当空会让「数量为 0 的采购单」在迁移后变成默认数量。
     */
    public boolean isEmpty() {
        return kind == Kind.EMPTY || (kind == Kind.TEXT && rawText.isBlank());
    }

}