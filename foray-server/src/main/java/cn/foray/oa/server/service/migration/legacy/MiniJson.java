package cn.foray.oa.server.service.migration.legacy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只够读飞书导出文件的极简 JSON 解析器。
 *
 * <p>为什么手写：见 {@link LegacySampleSource#parse} —— 迁移期需要的是**稳定**，
 * 而通用 JSON 库的数字类型（int/double/BigDecimal）、空值处理、键顺序都随版本/配置变化，
 * 任何一条变化都会让 {@link LegacyRecord#checksum()} 漂移，进而把整批数据误判成
 * {@code checksum_drift}。这里的取值规则自己定死：
 * <ul>
 *   <li>所有标量都保留原文（{@link #asText()}），不做数字归一；</li>
 *   <li>键顺序按文件出现顺序保留（{@code LinkedHashMap}）；</li>
 *   <li>不接受注释、尾逗号——导出文件本来就没有，多支持一种语法就多一种误解析的可能。</li>
 * </ul>
 *
 * <p>容量：导出文件可能几十 MB，这里用一次全量 {@code char[]} + 递归下降，不做流式解析；
 * 迁移是离线批处理，内存换实现简单是划算的。
 */
final class MiniJson {

    private enum Type {
        OBJECT, ARRAY, TEXT, NUMBER, BOOLEAN, NULL
    }

    private final Type type;

    private final Object value;

    private MiniJson(Type type, Object value) {
        this.type = type;
        this.value = value;
    }

    static MiniJson parse(String text) {
        Parser parser = new Parser(text == null ? "" : text);
        parser.skipWhitespace();
        MiniJson node = parser.readValue();
        parser.skipWhitespace();
        return node;
    }

    boolean isObject() {
        return type == Type.OBJECT;
    }

    boolean isArray() {
        return type == Type.ARRAY;
    }

    boolean isText() {
        return type == Type.TEXT;
    }

    boolean isNull() {
        return type == Type.NULL;
    }

    @SuppressWarnings("unchecked")
    Map<String, MiniJson> asObject() {
        return isObject() ? (Map<String, MiniJson>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    List<MiniJson> asArray() {
        return isArray() ? (List<MiniJson>) value : List.of();
    }

    MiniJson get(String key) {
        return asObject().get(key);
    }

    /**
     * 标量原文：文本取内容，数字取原始字面量，布尔取 true/false，null 为空串。
     */
    String asText() {
        if (type == Type.NULL || value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    boolean asBoolean(boolean defaultValue) {
        if (type == Type.BOOLEAN) {
            return Boolean.parseBoolean(String.valueOf(value));
        }
        if (type == Type.TEXT) {
            String text = String.valueOf(value).trim();
            if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
                return true;
            }
            if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
                return false;
            }
        }
        return defaultValue;
    }

    /**
     * 数字原文转十进制，非法返回 null（由调用方的默认值兜底，不抛异常）。
     */
    BigDecimal asDecimal() {
        try {
            String text = asText().trim();
            return text.isEmpty() ? null : new BigDecimal(text);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static final class Parser {

        private final char[] chars;

        private int pos;

        Parser(String text) {
            this.chars = text.toCharArray();
        }

        MiniJson readValue() {
            if (pos >= chars.length) {
                return new MiniJson(Type.NULL, null);
            }
            char c = chars[pos];
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> new MiniJson(Type.TEXT, readString());
                case 't', 'f' -> readBoolean();
                case 'n' -> readNull();
                default -> readNumber();
            };
        }

        void skipWhitespace() {
            while (pos < chars.length && Character.isWhitespace(chars[pos])) {
                pos++;
            }
        }

        private MiniJson readObject() {
            Map<String, MiniJson> map = new LinkedHashMap<>();
            pos++; // {
            skipWhitespace();
            if (pos < chars.length && chars[pos] == '}') {
                pos++;
                return new MiniJson(Type.OBJECT, map);
            }
            while (pos < chars.length) {
                skipWhitespace();
                if (chars[pos] != '"') {
                    break;
                }
                String key = readString();
                skipWhitespace();
                if (pos < chars.length && chars[pos] == ':') {
                    pos++;
                }
                skipWhitespace();
                map.put(key, readValue());
                skipWhitespace();
                if (pos < chars.length && chars[pos] == ',') {
                    pos++;
                    continue;
                }
                if (pos < chars.length && chars[pos] == '}') {
                    pos++;
                }
                break;
            }
            return new MiniJson(Type.OBJECT, map);
        }

        private MiniJson readArray() {
            List<MiniJson> list = new ArrayList<>();
            pos++; // [
            skipWhitespace();
            if (pos < chars.length && chars[pos] == ']') {
                pos++;
                return new MiniJson(Type.ARRAY, list);
            }
            while (pos < chars.length) {
                skipWhitespace();
                list.add(readValue());
                skipWhitespace();
                if (pos < chars.length && chars[pos] == ',') {
                    pos++;
                    continue;
                }
                if (pos < chars.length && chars[pos] == ']') {
                    pos++;
                }
                break;
            }
            return new MiniJson(Type.ARRAY, list);
        }

        private String readString() {
            StringBuilder sb = new StringBuilder();
            pos++; // "
            while (pos < chars.length) {
                char c = chars[pos++];
                if (c == '"') {
                    break;
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (pos >= chars.length) {
                    break;
                }
                char esc = chars[pos++];
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 3 < chars.length) {
                            String hex = new String(chars, pos, 4);
                            pos += 4;
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException ignored) {
                                sb.append('?');
                            }
                        }
                    }
                    default -> sb.append(esc);
                }
            }
            return sb.toString();
        }

        private MiniJson readBoolean() {
            if (chars[pos] == 't') {
                pos += 4;
                return new MiniJson(Type.BOOLEAN, "true");
            }
            pos += 5;
            return new MiniJson(Type.BOOLEAN, "false");
        }

        private MiniJson readNull() {
            pos += 4;
            return new MiniJson(Type.NULL, null);
        }

        private MiniJson readNumber() {
            int start = pos;
            while (pos < chars.length && "+-0123456789.eE".indexOf(chars[pos]) >= 0) {
                pos++;
            }
            if (start == pos) {
                // 认不出的字符：吞掉一个，避免死循环，值为 null
                pos++;
                return new MiniJson(Type.NULL, null);
            }
            return new MiniJson(Type.NUMBER, new String(chars, start, pos - start));
        }

    }

}