package cn.foray.oa.server.service.migration.legacy;

import cn.foray.oa.server.service.migration.ForayMigrationProperties;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 旧数据的读取入口：文件优先，样本兜底。
 *
 * <p>真实飞书导出是一个目录，每张表一个 JSON 文件，文件名为语义键
 * （{@code projects.json}、{@code tasks.json} …）。为了不让运维手动拆分导出文件，
 * 也接受 {@code foray.migration.table-alias} 把 {@code tasks} 绑到真实 table id，
 * 这样文件名可以是 {@code tblxxxx.json}。
 *
 * <p>本类只做「读成 {@link LegacyRecord}」，不做任何换算——
 * 换算（日期精度、枚举别名、人员双键）全部在迁移器里，便于单独测。
 */
@Slf4j
@Component
public class LegacySampleSource {

    @Resource
    private ForayMigrationProperties properties;

    /**
     * 取某张旧表的全部记录。
     *
     * @param table 旧表语义键
     * @return 旧记录列表，顺序与文件/样本一致
     */
    public List<LegacyRecord> load(LegacyTable table) {
        String sourcePath = properties.getSourcePath();
        if (sourcePath != null && !sourcePath.isBlank()) {
            List<LegacyRecord> records = readFromDirectory(Path.of(sourcePath), table);
            if (records != null) {
                return records;
            }
        }
        if (properties.isSampleEnabled()) {
            return LegacySampleBuilder.of(table);
        }
        return List.of();
    }

    /**
     * 当前是否有可用的数据源（文件或样本）。
     */
    public boolean hasSource() {
        String sourcePath = properties.getSourcePath();
        if (sourcePath != null && !sourcePath.isBlank() && Files.isDirectory(Path.of(sourcePath))) {
            return true;
        }
        return properties.isSampleEnabled();
    }

    /**
     * 从目录里读某张表；找不到对应文件返回 {@code null}，让调用方回落到样本。
     */
    private List<LegacyRecord> readFromDirectory(Path dir, LegacyTable table) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        List<String> candidates = new ArrayList<>();
        candidates.add(table.getLegacyTable() + ".json");
        String alias = properties.getTableAlias() == null ? null : properties.getTableAlias().get(table.getLegacyTable());
        if (alias != null && !alias.isBlank()) {
            candidates.add(alias.endsWith(".json") ? alias : alias + ".json");
        }
        for (String candidate : candidates) {
            Path file = dir.resolve(candidate);
            if (Files.isRegularFile(file)) {
                return parse(file);
            }
        }
        return null;
    }

    /**
     * 解析一个导出文件。格式见 {@link ForayMigrationProperties#getSourcePath()}。
     *
     * <p>刻意不引 JSON 库：导出文件是飞书官方格式，结构极浅（records → record_id/fields），
     * 用一个几百行的迷你解析器比引 Jackson 更可控——尤其是 checksum 对序列化稳定性的要求，
     * 见 {@link LegacyRecord#canonicalJson()}。
     */
    List<LegacyRecord> parse(Path file) {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException("读取迁移导出文件失败: " + file, ex);
        }
        MiniJson root = MiniJson.parse(text);
        List<MiniJson> rows;
        if (root.isArray()) {
            rows = root.asArray();
        } else if (root.isObject() && root.get("records") != null) {
            rows = root.get("records").isArray() ? root.get("records").asArray() : List.of();
        } else {
            log.warn("[load] 导出文件格式不认识，跳过: {}", file);
            return List.of();
        }
        List<LegacyRecord> records = new ArrayList<>(rows.size());
        for (MiniJson row : rows) {
            if (!row.isObject()) {
                continue;
            }
            String recordId = row.get("record_id") != null && row.get("record_id").isText()
                    ? row.get("record_id").asText() : null;
            MiniJson fieldsNode = row.get("fields");
            Map<String, LegacyCell> fields = new LinkedHashMap<>();
            if (fieldsNode != null && fieldsNode.isObject()) {
                for (Map.Entry<String, MiniJson> entry : fieldsNode.asObject().entrySet()) {
                    fields.put(entry.getKey(), toCell(entry.getValue()));
                }
            }
            boolean invalid = row.get("_invalid") != null && row.get("_invalid").asBoolean(false);
            String invalidMessage = row.get("_invalid_message") != null && row.get("_invalid_message").isText()
                    ? row.get("_invalid_message").asText() : null;
            if (recordId == null || recordId.isBlank()) {
                log.warn("[parse] 记录缺 record_id，跳过: {}", file);
                continue;
            }
            records.add(new LegacyRecord(recordId, fields, invalid, invalidMessage));
        }
        return records;
    }

    private static LegacyCell toCell(MiniJson node) {
        if (node == null || node.isNull()) {
            return LegacyCell.empty();
        }
        if (node.isArray()) {
            List<LegacyCell> items = new ArrayList<>();
            for (MiniJson child : node.asArray()) {
                items.add(toCell(child));
            }
            return LegacyCell.list(items);
        }
        if (node.isObject()) {
            Map<String, LegacyCell> map = new LinkedHashMap<>();
            for (Map.Entry<String, MiniJson> entry : node.asObject().entrySet()) {
                map.put(entry.getKey(), toCell(entry.getValue()));
            }
            return LegacyCell.map(map);
        }
        return LegacyCell.text(node.asText());
    }

}