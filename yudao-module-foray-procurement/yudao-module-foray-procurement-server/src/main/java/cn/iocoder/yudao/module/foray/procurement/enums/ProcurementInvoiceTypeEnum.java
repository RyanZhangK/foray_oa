package cn.iocoder.yudao.module.foray.procurement.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;

/**
 * 采购发票类型。
 *
 * @author foray
 */
@Getter
@AllArgsConstructor
public enum ProcurementInvoiceTypeEnum implements ArrayValuable<Integer> {

    VAT_SPECIAL(1, "增值税专用发票"),
    VAT_NORMAL(2, "增值税普通发票"),
    ELECTRONIC(3, "电子发票"),
    OTHER(9, "其他");

    public static final Integer[] ARRAYS = Arrays.stream(values()).map(ProcurementInvoiceTypeEnum::getType)
            .toArray(Integer[]::new);

    private final Integer type;
    private final String desc;

    @Override
    public Integer[] array() {
        return ARRAYS;
    }

    public static ProcurementInvoiceTypeEnum valueOf(Integer type) {
        return Arrays.stream(values()).filter(item -> Objects.equals(item.type, type)).findFirst().orElse(null);
    }

}