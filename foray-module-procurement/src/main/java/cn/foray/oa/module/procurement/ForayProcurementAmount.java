package cn.foray.oa.module.procurement;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 采购金额口径：总价 = 单价 × 数量，**服务端计算并落快照**。
 *
 * <p>旧门户的 {@code total_price} 是飞书公式列，前端提交时不带它；新实现把它落成真实的
 * {@code decimal(12,2)} 列，两件事必须一起做到：
 * <ol>
 *   <li>只认服务端算出的值，请求里带的 {@code totalPrice} 一律忽略（否则前端可以传 0.01）；</li>
 *   <li>落库前统一按 2 位小数 HALF_UP 收敛，避免 {@code 12.345} 四舍五入成 12.34 还是 12.35
 *       在不同数据库/驱动上给出不同答案。</li>
 * </ol>
 *
 * <p>三个空值语义（与旧门户表格一致，不要「顺手」改成 0）：
 * <ul>
 *   <li>单价为空 → 总价为空（还没询价，不是 0 元）；</li>
 *   <li>数量为空 → 按 1 算（旧门户默认数量 1）；</li>
 *   <li>单价 × 数量超过 {@code decimal(12,2)} 的上限 → 抛错，不静默截断成最大值。</li>
 * </ul>
 */
public final class ForayProcurementAmount {

    /**
     * {@code decimal(12,2)} 的整数部分最大 10 位，即 9999999999.99。
     */
    public static final BigDecimal MAX_TOTAL = new BigDecimal("9999999999.99");

    /**
     * 单价 / 数量的上限同为 {@code decimal(12,2)}。
     */
    public static final BigDecimal MAX_VALUE = MAX_TOTAL;

    /**
     * 数量缺省值：旧门户数量列的默认值。
     */
    public static final BigDecimal DEFAULT_QUANTITY = BigDecimal.ONE;

    private static final int SCALE = 2;

    private ForayProcurementAmount() {
    }

    /**
     * 计算总价。单价为空返回 {@code null}；数量为空按 1 处理。
     *
     * @param unitPrice 单价，可空
     * @param quantity  数量，可空
     * @return 两位小数的总价；单价为空时返回 {@code null}
     */
    public static BigDecimal total(BigDecimal unitPrice, BigDecimal quantity) {
        if (unitPrice == null) {
            return null;
        }
        BigDecimal qty = quantity == null ? DEFAULT_QUANTITY : quantity;
        if (unitPrice.signum() < 0) {
            throw new IllegalArgumentException("单价不能为负数：" + unitPrice.toPlainString());
        }
        if (qty.signum() < 0) {
            throw new IllegalArgumentException("数量不能为负数：" + qty.toPlainString());
        }
        if (unitPrice.compareTo(MAX_VALUE) > 0) {
            throw new IllegalArgumentException("单价超过 decimal(12,2) 上限：" + unitPrice.toPlainString());
        }
        if (qty.compareTo(MAX_VALUE) > 0) {
            throw new IllegalArgumentException("数量超过 decimal(12,2) 上限：" + qty.toPlainString());
        }
        BigDecimal total = unitPrice.multiply(qty).setScale(SCALE, RoundingMode.HALF_UP);
        if (total.compareTo(MAX_TOTAL) > 0) {
            throw new IllegalArgumentException(
                    "总价超过 decimal(12,2) 上限：" + total.toPlainString() + "（单价 " + unitPrice.toPlainString()
                            + " × 数量 " + qty.toPlainString() + "）");
        }
        return total;
    }

    /**
     * 与 {@link #total(BigDecimal, BigDecimal)} 同口径的字符串入口，
     * 供从请求里读取原始文本时使用；空串视为空值。
     */
    public static BigDecimal total(String unitPrice, String quantity) {
        return total(decimal(unitPrice), decimal(quantity));
    }

    /**
     * 金额 / 数量归一：空值返回 {@code null}，非空按 2 位小数 HALF_UP 收敛。
     */
    public static BigDecimal decimal(BigDecimal value) {
        return value == null ? null : value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 字符串转 {@code BigDecimal}，空串与空白视为空值。
     */
    public static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return decimal(new BigDecimal(value.trim()));
    }

    /**
     * 该值是否溢出 {@code decimal(12,2)}（供新增时的参数校验复用）。
     */
    public static boolean overflows(BigDecimal value) {
        return value != null && value.compareTo(MAX_VALUE) > 0;
    }

    /**
     * 金额展示口径：空值显示为空串，否则固定两位小数（前端导出对账用同一口径）。
     */
    public static String display(BigDecimal value) {
        return value == null ? "" : value.setScale(SCALE, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 两个数量是否相等（忽略标度差异，{@code 1} 与 {@code 1.00} 视为相同）。
     */
    public static boolean sameAmount(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.compareTo(right) == 0;
    }

    /**
     * 空安全的加法，用于采购汇总（阶段 4 的数据质量页也会用同一口径）。
     */
    public static BigDecimal plus(BigDecimal left, BigDecimal right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return left.add(right).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 便捷判空，避免各处重复写 {@code x == null || x.signum() == 0}。
     */
    public static boolean isZeroOrNull(BigDecimal value) {
        return value == null || value.signum() == 0;
    }

}