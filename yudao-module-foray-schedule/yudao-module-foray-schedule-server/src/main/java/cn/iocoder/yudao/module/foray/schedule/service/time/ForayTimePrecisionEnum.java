package cn.iocoder.yudao.module.foray.schedule.service.time;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;

import java.util.Arrays;

/**
 * 时间精度口径（对应旧 {@code ForayTimePrecisionEnum}，纯枚举，无 Spring 依赖）。
 *
 * <p>两种精度决定截止边界如何计算：
 * <ul>
 *   <li>{@link #DATE_ONLY}：只填年月日，边界取「截止日的次日 00:00（Asia/Shanghai）」，即这一天结束前都算未到期；</li>
 *   <li>{@link #EXACT_TIME}：精确到分秒，边界就是那个时刻本身。</li>
 * </ul>
 * 精度判错会让逾期 / 临期提示整体偏一天，所以缺省值必须显式钉住。
 *
 * <p>注意：本模块的 {@code type}（POINT / PERIOD）与 {@code precision} 相互独立——
 * POINT 可以带时间，PERIOD 可以只精确到日期；两者都按本枚举归一。
 */
public enum ForayTimePrecisionEnum implements ArrayValuable<Integer> {

    /**
     * 纯日期：用户只填了年月日。
     */
    DATE_ONLY(1, "纯日期"),

    /**
     * 精确时刻：用户填了时分（秒）。
     */
    EXACT_TIME(2, "精确时刻");

    private final int value;

    private final String label;

    /**
     * 默认精度。与旧门户一致：缺省按精确时刻处理（宁可早提醒，不要漏提醒）。
     */
    public static final ForayTimePrecisionEnum DEFAULT = EXACT_TIME;

    ForayTimePrecisionEnum(int value, String label) {
        this.value = value;
        this.label = label;
    }

    public int getValue() {
        return value;
    }

    public String getLabel() {
        return label;
    }

    @Override
    public Integer[] array() {
        return Arrays.stream(values()).map(ForayTimePrecisionEnum::getValue).toArray(Integer[]::new);
    }

    /**
     * 是否纯日期精度。
     */
    public boolean isDateOnly() {
        return this == DATE_ONLY;
    }

    /**
     * 按数值换算；空值或未知值一律回落 {@link #DEFAULT}，保证历史脏数据不炸业务。
     */
    public static ForayTimePrecisionEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

}