package cn.foray.oa.module.procurement;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;

/**
 * 物资采购的一级分类与编号缩写（{@code foray_procurement.category1}）。
 *
 * <p>口径来自旧门户 {@code app/portal/api.py::_PROC_CODE_PREFIX}，逐字对齐：
 * 电机 {@code DJ}、标准件 {@code BZJ}、加工件 {@code JGJ}、电子元器件 {@code DZ}、
 * 线材接插件 {@code XC}、工具耗材 {@code GJ}、其他 {@code QT}。
 *
 * <p>为什么缩写由服务端固定而不是让用户填：编号一旦生成就是对外可引用的业务主键
 * （采购单号进单据、进报销），缩写写错了历史单据就没法和分类对上。
 *
 * <p>顺序与旧门户下拉框一致——迁移后的二级分类联动过滤依赖这个顺序。
 */
@Getter
@AllArgsConstructor
public enum ForayProcurementCategoryEnum {

    MOTOR("电机", "DJ"),
    STANDARD_PART("标准件", "BZJ"),
    MACHINED_PART("加工件", "JGJ"),
    ELECTRONIC("电子元器件", "DZ"),
    WIRE("线材接插件", "XC"),
    TOOL("工具耗材", "GJ"),
    OTHER("其他", "QT");

    /**
     * 兜底缩写：未知分类退化为「其他」的缩写，避免历史脏数据取不到号。
     */
    public static final String FALLBACK_ABBR = "QT";

    /**
     * 一级分类中文名，同时是 {@code foray_procurement.category1} 的落库值。
     */
    private final String name;

    /**
     * 编号里的分类缩写，2~3 位大写字母。
     */
    private final String abbr;

    /**
     * 按中文名反查。传入 {@code null} 或未知值时返回 {@code null}，
     * 让调用方决定是报错还是退化，而不是在这里静默替换。
     */
    public static ForayProcurementCategoryEnum of(String name) {
        if (name == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(item -> item.name.equals(name.trim()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 取编号缩写，未知分类退化为 {@link #FALLBACK_ABBR}（与旧门户一致）。
     *
     * <p>注意：退化只影响「取号不崩」，业务校验仍然会拦住非法分类——
     * 两条路径分开是刻意的，别把兜底当成校验。
     */
    public static String abbrOf(String name) {
        ForayProcurementCategoryEnum category = of(name);
        return category == null ? FALLBACK_ABBR : category.abbr;
    }

    /**
     * 一级分类的中文名清单，供前端下拉与契约测试使用。
     */
    public static List<String> names() {
        return Arrays.stream(values()).map(ForayProcurementCategoryEnum::getName).toList();
    }

}