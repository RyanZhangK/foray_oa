package cn.foray.oa.server.service.migration.legacy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 旧飞书 Base 的一条记录（一张表的某一行），以及它的 checksum。
 *
 * <p>checksum 是幂等与漂移检测的枢纽（docs/stage0-id-mapping.md §2）：
 * 同一份导出再跑一次，checksum 不变就说明旧记录没被改过，走 update 分支即可；
 * 变了就登记 {@code checksum_drift}，让人决定是重新迁一遍还是接受现状。
 *
 * <p><b>checksum 的算法必须冻结</b>：{@code sha256(canonicalJson)}，其中 canonicalJson 为
 * <pre>{"fields":{"列名":"单元格 JSON",...},"record_id":"recxxx","invalid":false}</pre>
 * 列名按字典序排列，单元格 JSON 由 {@link LegacyCellJson} 以固定规则输出。
 * 只要这三条规则不变，跨机器、跨重启、跨 JDK 小版本的 checksum 都一致。
 */
public final class LegacyRecord {

    private final String recordId;

    /**
     * 列名 → 单元格。用 TreeMap 是为了让 checksum 与遍历顺序无关。
     */
    private final Map<String, LegacyCell> fields;

    private final boolean invalid;

    /**
     * 旧系统给出的非法原因（{@code _invalid_message}），无则 null。
     */
    private final String invalidMessage;

    public LegacyRecord(String recordId, Map<String, LegacyCell> fields, boolean invalid, String invalidMessage) {
        this.recordId = recordId;
        this.fields = new TreeMap<>(fields == null ? Map.of() : fields);
        this.invalid = invalid;
        this.invalidMessage = invalidMessage;
    }

    public static LegacyRecord of(String recordId, Map<String, LegacyCell> fields) {
        return new LegacyRecord(recordId, fields, false, null);
    }

    public String getRecordId() {
        return recordId;
    }

    public Map<String, LegacyCell> getFields() {
        return fields;
    }

    public boolean isInvalid() {
        return invalid;
    }

    public String getInvalidMessage() {
        return invalidMessage;
    }

    /**
     * 取单元格；列不存在返回空单元格，调用方无需判空。
     */
    public LegacyCell cell(String fieldName) {
        return fields.getOrDefault(fieldName, LegacyCell.empty());
    }

    public boolean has(String fieldName) {
        return !cell(fieldName).isEmpty();
    }

    public LegacyRecord withInvalid(String message) {
        return new LegacyRecord(recordId, fields, true, message);
    }

    /**
     * 规范化 JSON，checksum 的输入。
     */
    public String canonicalJson() {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        LegacyCellJson.writeStringLiteral(sb, "fields");
        sb.append(':');
        Map<String, LegacyCell> sorted = new TreeMap<>(fields);
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, LegacyCell> entry : sorted.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            LegacyCellJson.writeStringLiteral(sb, entry.getKey());
            sb.append(':');
            // 必须走 writeCell 而不是直接取 rawText：
            // 列表单元格的 rawText 是一段**字符串化后的 JSON**（如 "[\"a\"]"），
            // 直接写会把所有列表列都压成字符串，类型差异在 checksum 里就消失了。
            LegacyCellJson.writeCell(sb, entry.getValue());
        }
        sb.append('}');
        sb.append(',');
        LegacyCellJson.writeStringLiteral(sb, "record_id");
        sb.append(':');
        LegacyCellJson.writeStringLiteral(sb, recordId == null ? "" : recordId);
        sb.append(',');
        // 旧系统自己的校验标记也算进 checksum：一条记录从「非法」被人工修成「合法」，
        // 源数据变了但业务列可能一字未改，不算进 checksum 就会被当成「没变」而漏掉。
        LegacyCellJson.writeStringLiteral(sb, "invalid");
        sb.append(':');
        sb.append(invalid);
        sb.append('}');
        return sb.toString();
    }

    /**
     * sha256(canonicalJson) 的十六进制小写串，与 {@code foray_legacy_id_map.checksum char(64)} 对齐。
     */
    public String checksum() {
        return sha256(canonicalJson());
    }

    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            // SHA-256 是 JDK 强制实现的算法，走不到这里；真走到了说明 JRE 被裁剪过，直接失败更好。
            throw new IllegalStateException("JRE 缺少 SHA-256 实现", ex);
        }
    }

    /**
     * 便捷构造：按「列名, 单元格」交替的可变参数建记录，供样本生成器与测试使用。
     */
    public static Map<String, LegacyCell> fieldsOf(Object... pairs) {
        Map<String, LegacyCell> fields = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            fields.put(String.valueOf(pairs[i]), (LegacyCell) pairs[i + 1]);
        }
        return fields;
    }

}