package cn.foray.oa.server.service.migration.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 写出工具，只服务于 {@link LegacyCell#getRawText()} 与 checksum 计算。
 *
 * <p>为什么不引 Jackson：迁移期需要的是**稳定的字节序列**——同一份导出跑两次，
 * checksum 必须完全一样。Jackson 的字段顺序、空值处理、数字格式都随版本与配置变化，
 * 一个依赖小版本升级就可能让所有 checksum 漂移，进而把整批数据误判成
 * {@code checksum_drift}。这里手写 60 行，序列化规则自己定死：
 * <ul>
 *   <li>列表保序；</li>
 *   <li>对象按 key 字典序输出（{@link java.util.TreeMap} 语义由调用方保证）；</li>
 *   <li>只转义必须转义的 5 个字符，其余原样；</li>
 *   <li>数字不做任何格式化，直接取原文。</li>
 * </ul>
 */
final class LegacyCellJson {

    private LegacyCellJson() {
    }

    static String writeRawList(List<LegacyCell> items) {
        StringBuilder sb = new StringBuilder();
        writeList(sb, items);
        return sb.toString();
    }

    static String writeRawMap(Map<String, LegacyCell> entries) {
        StringBuilder sb = new StringBuilder();
        writeMap(sb, entries);
        return sb.toString();
    }

    static void writeList(StringBuilder sb, List<LegacyCell> items) {
        sb.append('[');
        boolean first = true;
        for (LegacyCell item : items == null ? List.<LegacyCell>of() : items) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            writeCell(sb, item);
        }
        sb.append(']');
    }

    static void writeMap(StringBuilder sb, Map<String, LegacyCell> entries) {
        sb.append('{');
        boolean first = true;
        List<String> keys = new ArrayList<>(entries == null ? Map.<String, LegacyCell>of().keySet() : entries.keySet());
        keys.sort(String::compareTo);
        for (String key : keys) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            writeString(sb, key);
            sb.append(':');
            writeCell(sb, entries.get(key));
        }
        sb.append('}');
    }

    private static void writeCell(StringBuilder sb, LegacyCell cell) {
        if (cell == null) {
            sb.append("null");
            return;
        }
        switch (cell.getKind()) {
            case LIST -> writeList(sb, cell.getList());
            case MAP -> writeMap(sb, cell.getMap());
            case EMPTY -> sb.append("null");
            default -> writeString(sb, cell.getRawText());
        }
    }

    /**
     * 写一个带引号的字符串字面量，供 {@link LegacyRecord#canonicalJson()} 拼外层对象使用。
     */
    static void writeStringLiteral(StringBuilder sb, String text) {
        writeString(sb, text);
    }

    private static void writeString(StringBuilder sb, String text) {
        if (text == null) {
            sb.append("null");
            return;
        }
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

}