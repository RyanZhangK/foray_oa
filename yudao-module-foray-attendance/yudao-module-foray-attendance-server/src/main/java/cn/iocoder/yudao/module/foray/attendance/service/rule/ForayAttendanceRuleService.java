package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleUpdateReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;

/**
 * 考勤规则 Service 接口。
 *
 * <p>周要求阈值的<b>唯一</b>读取入口。纯函数 {@code ForayAttendanceCalculator} 不自己决定阈值，
 * 一律由这里取、由调用方传入——「规则可配置」这件事只有一处实现。
 */
public interface ForayAttendanceRuleService {

    /**
     * 取当前生效的规则：本租户规则 → 全局默认规则（tenant_id=0）→ 内置兜底。
     *
     * <p>返回值一定非空；走到兜底时会把「用什么值、为什么」打进 warn 日志。
     */
    ForayAttendanceRuleDO getEffectiveRule();

    /**
     * 取当前生效的周要求（分钟）。语义同 {@link #getEffectiveRule()}。
     */
    int getRequiredMinutesPerWeek();

    /**
     * 修改规则（只影响之后的结算，历史快照有自己的一份）。
     */
    void updateRule(ForayAttendanceRuleUpdateReqVO reqVO);

    /**
     * 取规则详情。
     */
    ForayAttendanceRuleDO getRule(Long id);

}
