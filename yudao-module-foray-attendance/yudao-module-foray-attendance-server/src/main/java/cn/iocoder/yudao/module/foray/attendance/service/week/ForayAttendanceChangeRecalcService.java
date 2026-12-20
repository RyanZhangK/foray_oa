package cn.iocoder.yudao.module.foray.attendance.service.week;

import java.time.LocalDate;
import java.util.Collection;

/**
 * 变更重算（CHANGE_RECALC）入口：由数据变更驱动，只重算「受影响且已有结算版本」的用户周。
 *
 * <p>调用方在业务事务内调用；实现会在事务提交后（无事务则立即）触发重算，
 * 保证不会把尚未提交的打卡/请假/规则读成旧数据，也不会让重算失败影响主业务。
 */
public interface ForayAttendanceChangeRecalcService {

    /** 打卡/请假数据变更后，重算指定用户受影响周（已结算且指纹变化才追加新版本）。 */
    void recalcForUserWeeks(Long userId, Collection<LocalDate> weekStarts);

    /** 规则变更后，对回看窗口内已有结算版本的用户周做有界分批重算。 */
    void recalcForRuleChange();

}
