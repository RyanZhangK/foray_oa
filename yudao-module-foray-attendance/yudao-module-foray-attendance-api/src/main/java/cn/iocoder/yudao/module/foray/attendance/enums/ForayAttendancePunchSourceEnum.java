package cn.iocoder.yudao.module.foray.attendance.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 打卡来源枚举（对应 {@code foray_attendance_punch.source}）。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendancePunchSourceEnum {

    WEB(1, "网页"),
    MOBILE(2, "移动端"),
    CORRECTION(3, "更正补录"),
    IMPORT(4, "导入");

    /**
     * 来源
     */
    private final Integer source;
    /**
     * 名字
     */
    private final String name;

    /**
     * 客户端可以直接声明的来源：更正只能由服务端走更正接口产生（{@code corrected_from_id} 必须有值），
     * 导入只属于批处理，二者都不接受客户端传参。
     */
    public static boolean isClientDeclarable(Integer source) {
        return WEB.getSource().equals(source) || MOBILE.getSource().equals(source);
    }

    public static ForayAttendancePunchSourceEnum valueOf(Integer source) {
        return Arrays.stream(values())
                .filter(item -> item.getSource().equals(source))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知的打卡来源：" + source));
    }

}