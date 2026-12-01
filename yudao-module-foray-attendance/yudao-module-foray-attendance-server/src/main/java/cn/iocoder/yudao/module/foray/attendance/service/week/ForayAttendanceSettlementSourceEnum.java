package cn.iocoder.yudao.module.foray.attendance.service.week;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 结算触发来源。
 *
 * <p>放在 server 模块而不是 api：它只描述「这一次结算是谁触发的」，属于服务端内部细节，
 * 别的模块不需要知道。
 */
@Getter
@AllArgsConstructor
public enum ForayAttendanceSettlementSourceEnum {

    JOB(1, "定时任务"),
    MANUAL(2, "手动触发");

    private final Integer source;
    private final String name;

}
