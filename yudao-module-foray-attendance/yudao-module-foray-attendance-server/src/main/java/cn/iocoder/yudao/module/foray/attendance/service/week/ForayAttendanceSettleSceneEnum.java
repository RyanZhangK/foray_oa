package cn.iocoder.yudao.module.foray.attendance.service.week;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 本次结算操作的场景（契约 §6.9 / D6）：1 正常周结算、2 漏算补偿、3 变更重算。
 *
 * <p>场景是「本次操作」的语义，由服务端入口与目标唯一确定，客户端不可指定；
 * 默认不落表（保留已有的 settlement_source 语义不变）。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendanceSettleSceneEnum {

    NORMAL(1, "正常周结算"),
    COMPENSATION(2, "漏算补偿"),
    CHANGE_RECALC(3, "变更重算");

    private final Integer scene;
    private final String name;

}
