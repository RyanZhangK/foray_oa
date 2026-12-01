package cn.iocoder.yudao.module.foray.procurement.util;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 采购编号规则：{@code <赛季>-<分类缩写>-<4 位流水>}，例如 {@code 2027-BZJ-0001}。
 *
 * <p>口径来自 {@code docs/procurement-detail.md} 与 {@code app/portal/api.py::_procurement_next_code}：
 * 旧实现「读整表取最大号 + 1」在并发下会撞号，本类只负责<b>拼装与解析</b>，
 * 真正的取号交给数据库（{@code foray_procurement_code_seq} 的唯一键 + 原子自增，
 * 申请表的 {@code application_no} 唯一索引兜底）。
 *
 * <p>三个约束刻意写死在这里：
 * <ol>
 *   <li>流水号固定 4 位补零，超过 9999 也不截断——宁可编号变长，也不让两张单撞同一个号；</li>
 *   <li>解析时按「最后一个连字符之前是分类缩写」切分，因为赛季名本身可能带连字符；</li>
 *   <li>大小写不敏感地接受输入，但输出一律大写，保证唯一索引上不会出现 {@code bzj} 与 {@code BZJ} 两条。</li>
 * </ol>
 *
 * @author foray
 */
public final class ForayProcurementCode {

    /**
     * 编号里允许的最大流水位数：超过 6 位说明数据源已经错了，不应该继续拼。
     */
    private static final int MAX_SEQ_DIGITS = 6;

    private static final Pattern PATTERN = Pattern.compile("^([^-]+)-([A-Z]+)-(\\d{4,6})$");

    private ForayProcurementCode() {
    }

    /**
     * 拼装编号。{@code season} 允许带「赛季」后缀（{@code 2027赛季}）也允许只给年份。
     *
     * @param season    赛季，例如 {@code 2027赛季} 或 {@code 2027}
     * @param category1 一级分类中文名
     * @param seq       从 1 开始的流水号
     * @return 形如 {@code 2027-BZJ-0001} 的编号
     */
    public static String format(String season, String category1, int seq) {
        String seasonPart = seasonPart(season);
        String abbr = ForayProcurementCategoryEnum.abbrOf(category1);
        if (seq <= 0) {
            throw new IllegalArgumentException("采购流水号必须从 1 开始，实际 " + seq);
        }
        String digits = digits(seq);
        if (digits.length() > MAX_SEQ_DIGITS) {
            throw new IllegalArgumentException("采购流水号超过 " + MAX_SEQ_DIGITS + " 位，数据异常：" + seq);
        }
        return seasonPart + "-" + abbr + "-" + digits;
    }

    /**
     * 赛季归一：去掉末尾的「赛季」两字，只留可比较的前缀（{@code 2027赛季 → 2027}）。
     */
    public static String seasonPart(String season) {
        if (season == null || season.isBlank()) {
            throw new IllegalArgumentException("采购编号必须有赛季");
        }
        String trimmed = season.trim();
        if (trimmed.endsWith("赛季")) {
            trimmed = trimmed.substring(0, trimmed.length() - 2);
        }
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("采购编号的赛季不能为空");
        }
        return trimmed.toUpperCase();
    }

    /**
     * 是否为合法编号。
     */
    public static boolean isValid(String code) {
        return code != null && PATTERN.matcher(code.trim().toUpperCase()).matches();
    }

    /**
     * 解析出流水号；编号非法时抛 {@link IllegalArgumentException}，
     * 避免调用方拿到 0 之后静默地从头开始发号。
     */
    public static int parseSeq(String code) {
        if (code == null) {
            throw new IllegalArgumentException("采购编号不能为空");
        }
        Matcher matcher = PATTERN.matcher(code.trim().toUpperCase());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("采购编号格式非法：" + code);
        }
        return Integer.parseInt(matcher.group(3));
    }

    /**
     * 取编号里的分类缩写；非法编号返回空串。
     */
    public static String parseAbbr(String code) {
        if (code == null) {
            return "";
        }
        Matcher matcher = PATTERN.matcher(code.trim().toUpperCase());
        return matcher.matches() ? matcher.group(2) : "";
    }

    /**
     * 取编号里的赛季段；非法编号返回空串。
     */
    public static String parseSeason(String code) {
        if (code == null) {
            return "";
        }
        Matcher matcher = PATTERN.matcher(code.trim().toUpperCase());
        return matcher.matches() ? matcher.group(1) : "";
    }

    /**
     * 取号表的主键之一 {@code cat_abbr}：未知分类退化为 {@code QT}，
     * 与 {@link ForayProcurementCategoryEnum#abbrOf(String)} 同源。
     */
    public static String abbrOf(String category1) {
        return ForayProcurementCategoryEnum.abbrOf(category1);
    }

    private static String digits(int seq) {
        String raw = Integer.toString(seq);
        if (raw.length() >= 4) {
            return raw;
        }
        return "0".repeat(4 - raw.length()) + raw;
    }

    /**
     * 判断两个编号是否指向同一个采购单（忽略大小写与首尾空格）。
     */
    public static boolean sameCode(String left, String right) {
        return Objects.equals(normalize(left), normalize(right));
    }

    private static String normalize(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

}