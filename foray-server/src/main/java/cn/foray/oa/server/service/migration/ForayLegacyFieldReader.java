package cn.foray.oa.server.service.migration;

import cn.foray.oa.module.core.business.ForayDueRule;
import cn.foray.oa.server.service.migration.legacy.LegacyCell;
import cn.foray.oa.server.service.migration.legacy.LegacyRecord;
import cn.foray.oa.server.service.migration.legacy.LegacyTable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 旧单元格 → 新列值的唯一换算入口。
 *
 * <p>docs/stage0-field-mapping.md §0.1 讲了 10 种「旧值形状」，这 10 种若散落在 7 个
 * 迁移处理器里各写一遍，同一个脏数据在不同表就会得到不同结果。所以这里集中实现，
 * 并且**所有失败都不抛异常**：调用方拿到 {@code null} 之后自己决定「默认值 + 记清单」
 * 还是「整条丢弃」，不会因为一行脏数据打断整批迁移。
 */
@Slf4j
@Service
public class ForayLegacyFieldReader {

    /**
     * 旧 Base 导出的毫秒时间戳按北京时区理解：比赛、例会、值日都发生在本地日历上，
     * 用 UTC 解析会让「周一的值日」偶尔落到周日。
     */
    public static final ZoneId ZONE = ForayDueRule.ZONE;

    // ==================== 基础读取 ====================

    /**
     * 取字段文本；空值返回 null 而不是空串，方便下游判断「没填」。
     */
    public String text(LegacyRecord record, String field) {
        LegacyCell cell = record == null ? null : record.cell(field);
        if (cell == null || cell.isEmpty()) {
            return null;
        }
        String raw = cell.getRawText();
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    /**
     * 取整型；文本形式的数字（{@code "4"}）也认。
     */
    public Integer integer(LegacyRecord record, String field) {
        String raw = text(record, field);
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException ex) {
            log.debug("[integer] 字段 {} 不是整数：{}", field, raw);
            return null;
        }
    }

    /**
     * 取长整型。
     */
    public Long longValue(LegacyRecord record, String field) {
        String raw = text(record, field);
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException ex) {
            log.debug("[long] 字段 {} 不是整数：{}", field, raw);
            return null;
        }
    }

    /**
     * 取金额/数量；允许千分位与货币符号，返回 null 表示无法识别。
     */
    public BigDecimal decimal(LegacyRecord record, String field) {
        return decimal(text(record, field));
    }

    /**
     * 文本转金额：去掉千分位与货币符号后再解析。
     */
    public BigDecimal decimal(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.trim()
                .replace("￥", "").replace("¥", "").replace("$", "")
                .replace(",", "").replace("，", "")
                .trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException ex) {
            log.debug("[decimal] 无法解析的金额：{}", raw);
            return null;
        }
    }

    /**
     * 取布尔：认 true/false、是/否、已/未、1/0。
     */
    public Boolean bool(LegacyRecord record, String field) {
        String raw = text(record, field);
        if (raw == null) {
            return null;
        }
        return switch (raw.toLowerCase()) {
            case "true", "1", "是", "已", "yes", "y" -> Boolean.TRUE;
            case "false", "0", "否", "未", "no", "n" -> Boolean.FALSE;
            default -> {
                log.debug("[bool] 字段 {} 不是布尔值：{}", field, raw);
                yield null;
            }
        };
    }

    // ==================== 时间 ====================

    /**
     * 取时刻：接受毫秒时间戳（数字串）与常见日期字符串（{@code 2026-03-25 18:00}）。
     */
    public LocalDateTime dateTime(LegacyRecord record, String field) {
        String raw = text(record, field);
        if (raw == null) {
            return null;
        }
        if (isDigits(raw)) {
            try {
                return LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(raw)), ZONE);
            } catch (NumberFormatException | DateTimeException ex) {
                log.debug("[datetime] 时间戳溢出：{}", raw);
                return null;
            }
        }
        String normalized = raw.replace('/', '-').replace('T', ' ').trim();
        try {
            if (normalized.length() == 10) {
                return LocalDate.parse(normalized).atStartOfDay();
            }
            if (normalized.length() == 16) {
                return LocalDateTime.parse(normalized.replace(' ', 'T'));
            }
            return LocalDateTime.parse(normalized.length() > 19 ? normalized.substring(0, 19).replace(' ', 'T')
                    : normalized.replace(' ', 'T'));
        } catch (DateTimeException ex) {
            log.debug("[datetime] 无法解析的日期：{}", raw);
            return null;
        }
    }

    /**
     * 取纯日期：{@code dateTime} 的日历部分；旧表里时间戳表示「某天的 00:00」时同样适用。
     */
    public LocalDate date(LegacyRecord record, String field) {
        LocalDateTime time = dateTime(record, field);
        return time == null ? null : time.toLocalDate();
    }

    // ==================== 列表与关联 ====================

    /**
     * 取多选/人员/关联里的「第一个值」。
     */
    public String firstText(LegacyCell cell) {
        if (cell == null || cell.isEmpty()) {
            return null;
        }
        if (cell.getKind() == LegacyCell.Kind.TEXT) {
            return cell.getRawText().trim();
        }
        for (LegacyCell item : cell.getList()) {
            String value = item.getKind() == LegacyCell.Kind.TEXT
                    ? item.getRawText()
                    : (item.getMap().containsKey("name") ? item.getMap().get("name").getRawText() : null);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    /**
     * 取多选的全部值（去空、保序）。
     */
    public List<String> allTexts(LegacyCell cell) {
        List<String> result = new ArrayList<>();
        if (cell == null || cell.isEmpty()) {
            return result;
        }
        if (cell.getKind() == LegacyCell.Kind.TEXT) {
            String raw = cell.getRawText();
            if (raw != null && !raw.isBlank()) {
                result.add(raw.trim());
            }
            return result;
        }
        for (LegacyCell item : cell.getList()) {
            if (item.getKind() == LegacyCell.Kind.TEXT) {
                String raw = item.getRawText();
                if (raw != null && !raw.isBlank()) {
                    result.add(raw.trim());
                }
            } else if (item.getMap().containsKey("name")) {
                String raw = item.getMap().get("name").getRawText();
                if (raw != null && !raw.isBlank()) {
                    result.add(raw.trim());
                }
            }
        }
        return result;
    }

    /**
     * 取关联记录的 record_id 列表（旧导出形状 {@code [{table_id, record_ids:[...]}]}）。
     *
     * <p>兼容两种退化形状：数组里直接是 record_id 文本；或单元格本身就是一条 id 文本。
     */
    public List<String> linkIds(LegacyCell cell) {
        List<String> result = new ArrayList<>();
        if (cell == null || cell.isEmpty()) {
            return result;
        }
        if (cell.getKind() == LegacyCell.Kind.TEXT) {
            result.add(cell.getRawText().trim());
            return result;
        }
        for (LegacyCell item : cell.getList()) {
            if (item.getKind() == LegacyCell.Kind.TEXT) {
                result.add(item.getRawText().trim());
                continue;
            }
            LegacyCell ids = item.getMap().get("record_ids");
            if (ids == null) {
                continue;
            }
            for (LegacyCell id : ids.getList()) {
                if (id.getKind() == LegacyCell.Kind.TEXT && id.getRawText() != null && !id.getRawText().isBlank()) {
                    result.add(id.getRawText().trim());
                }
            }
        }
        return result;
    }

    /**
     * 取人员数组里的 {@code (open_id, 姓名)} 二元组；旧导出是 {@code [{id, name}]}。
     */
    public List<Person> persons(LegacyCell cell) {
        List<Person> result = new ArrayList<>();
        if (cell == null || cell.isEmpty()) {
            return result;
        }
        if (cell.getKind() == LegacyCell.Kind.TEXT) {
            result.add(new Person(null, cell.getRawText().trim()));
            return result;
        }
        for (LegacyCell item : cell.getList()) {
            if (item.getKind() == LegacyCell.Kind.MAP) {
                result.add(new Person(mapText(item.getMap(), "id"), mapText(item.getMap(), "name")));
            } else if (item.getKind() == LegacyCell.Kind.TEXT && !item.getRawText().isBlank()) {
                result.add(new Person(null, item.getRawText().trim()));
            }
        }
        return result;
    }

    private String mapText(Map<String, LegacyCell> map, String key) {
        LegacyCell cell = map.get(key);
        if (cell == null || cell.isEmpty()) {
            return null;
        }
        String raw = cell.getRawText();
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    /**
     * 旧人员引用。
     *
     * @param openId 飞书 user_id / open_id；旧导出里叫 {@code id}
     * @param name   姓名；旧导出里叫 {@code name}
     */
    public record Person(String openId, String name) {
    }

    /**
     * 旧表名，用来写 issue 的 {@code legacy_table}。
     */
    public String legacyTableCode(LegacyTable table) {
        return table == null ? null : table.getLegacyTable();
    }

    private static boolean isDigits(String raw) {
        if (raw.isEmpty()) {
            return false;
        }
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return true;
    }

}