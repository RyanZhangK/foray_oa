package cn.iocoder.yudao.module.foray.procurement.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 采购金额口径：总价 = 单价 × 数量，<b>服务端计算并落快照</b>。
 *
 * <p>为什么必须是纯服务端计算：
 * <ol>
 *   <li>只认服务端算出的值，请求里带的 {@code totalPrice} / {@code amount} 一律忽略（否则前端可以传 0.01）；</li>
 *   <li>落库前统一按 2 位小数 HALF_UP 收敛，避免 {@code 12.345} 在不同数据库/驱动上给出不同答案；</li>
 *   <li>合计金额同样由服务端逐条汇总，不接受客户端传的合计。</li>
 * </ol>
 *
 * <p>三个空值语义（与旧门户表格一致，不要「顺手」改成 0）：
 * <ul>
 *   <li>单价为空 → 总价为空（还没询价，不是 0 元）；</li>
 *   <li>数量为空 → 按 1 算（旧门户默认数量 1）；</li>
 *   <li>单价 × 数量超过 {@code decimal(18,2)} 的上限 → 抛错，不静默截断成最大值。</li>
 * </ul>
 *
 * <p>与 d419f79 的 {@code ForayProcurementAmount} 相比，本版按需求把金额列扩到 {@code decimal(18,2)}
 * （整数部分 16 位），数量列 {@code decimal(18,4)}；数值语义完全一致。
 *
 * @author foray
 */
public final class ForayProcurementAmount {

    /**
     * {@code decimal(18,2)} 的整数部分最大 16 位，即 9999999999999999.99。
     */
    public static final BigDecimal MAX_TOTAL = new BigDecimal("9999999999999999.99");

    /**
     * 单价 / 数量的上限：与金额列同口径。
     */
    public static final BigDecimal MAX_VALUE = MAX_TOTAL;

    /**
     * 数量的精度：{@code decimal(18,4)}。
     */
    public static final int MAX_QUANTITY_SCALE = 4;

    /**
     * 数量的绝对值上限（decimal(18,4) 整数部分 14 位）。
     */
    public static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999999.9999");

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
            throw new IllegalArgumentException("单价超过 decimal(18,2) 上限：" + unitPrice.toPlainString());
        }
        if (qty.compareTo(MAX_VALUE) > 0) {
            throw new IllegalArgumentException("数量超过上限：" + qty.toPlainString());
        }
        BigDecimal total = unitPrice.multiply(qty).setScale(SCALE, RoundingMode.HALF_UP);
        if (total.compareTo(MAX_TOTAL) > 0) {
            throw new IllegalArgumentException(
                    "总价超过 decimal(18,2) 上限：" + total.toPlainString() + "（单价 " + unitPrice.toPlainString()
                            + " × 数量 " + qty.toPlainString() + "）");
        }
        return total;
    }

    /**
     * 明细金额：语义同 {@link #total(BigDecimal, BigDecimal)}，命名更贴近「明细行金额」。
     */
    public static BigDecimal itemAmount(BigDecimal unitPrice, BigDecimal quantity) {
        return total(unitPrice, quantity);
    }

    /**
     * 汇总合计金额：忽略空明细，统一 2 位小数 HALF_UP。
     *
     * @param amounts 明细金额数组，允许 null / 空
     * @return 合计金额；没有任何有效明细时返回 0.00
     */
    public static BigDecimal sumTotal(BigDecimal... amounts) {
        BigDecimal result = BigDecimal.ZERO;
        if (amounts == null) {
            return priceScale(result);
        }
        for (BigDecimal amount : amounts) {
            if (amount != null) {
                result = result.add(amount);
            }
        }
        result = priceScale(result);
        if (result.compareTo(MAX_TOTAL) > 0) {
            throw new IllegalArgumentException("合计金额超过 decimal(18,2) 上限：" + result.toPlainString());
        }
        return result;
    }

    /**
     * 收敛为 2 位小数；null 按 0 处理（仅用于合计这类确实需要数值的场景）。
     */
    public static BigDecimal priceScale(BigDecimal price) {
        return (price == null ? BigDecimal.ZERO : price).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 校验数量精度与上限（{@code decimal(18,4)}）。
     *
     * @param quantity 数量
     * @param required 是否必填
     * @return 归一化后的数量（去除尾随 0 的过期精度不处理，保留原值）
     */
    public static BigDecimal checkQuantity(BigDecimal quantity, boolean required) {
        if (quantity == null) {
            if (required) {
                throw new IllegalArgumentException("数量不能为空");
            }
            return DEFAULT_QUANTITY;
        }
        if (quantity.signum() < 0) {
            throw new IllegalArgumentException("数量不能为负数：" + quantity.toPlainString());
        }
        if (quantity.scale() > MAX_QUANTITY_SCALE && quantity.stripTrailingZeros().scale() > MAX_QUANTITY_SCALE) {
            throw new IllegalArgumentException("数量精度超过 " + MAX_QUANTITY_SCALE + " 位小数：" + quantity.toPlainString());
        }
        if (quantity.compareTo(MAX_QUANTITY) > 0) {
            throw new IllegalArgumentException("数量超过上限：" + quantity.toPlainString());
        }
        return quantity;
    }

}