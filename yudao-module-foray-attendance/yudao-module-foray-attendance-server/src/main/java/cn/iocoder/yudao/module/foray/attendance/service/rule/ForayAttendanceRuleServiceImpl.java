package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleUpdateReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.RULE_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.RULE_REQUIRED_MINUTES_INVALID;

/**
 * 考勤规则 Service 实现。
 *
 * <p>三级取值，越往后越「不体面」，所以越往后日志越响：
 * <ol>
 *   <li>本租户启用中的规则——正常路径，静默；</li>
 *   <li>{@code tenant_id = 0} 的全局默认规则——多租户下新租户还没配规则时的过渡，info 日志；</li>
 *   <li>常量 {@code 1800}——规则表被清空等异常情况，warn 日志并带上租户号，方便排查。</li>
 * </ol>
 * 取值必须是「可解释的」：出问题时能直接看出结论用的是哪条规则、哪个数值。
 */
@Service
@Slf4j
public class ForayAttendanceRuleServiceImpl implements ForayAttendanceRuleService {

    /**
     * 规则表整行缺失时的兜底规则编号哨兵值。
     *
     * <p>快照里的 {@code rule_id} 必须能回答「这条结论是按哪条规则算的」（L1）。用 NULL 回答不了，
     * 还让「规则缺失」与「字段没赋值」两种情况无法区分；0 是自增主键永远不会取到的值。
     */
    public static final long FALLBACK_RULE_ID = 0L;

    /**
     * 全局默认规则的内置兜底值（分钟），与 {@link ForayAttendanceCalculator#DEFAULT_REQUIRED_MINUTES} 同源。
     */
    static final int FALLBACK_REQUIRED_MINUTES = ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES;

    @Resource
    private ForayAttendanceRuleMapper ruleMapper;

    @Override
    public ForayAttendanceRuleDO getEffectiveRule() {
        ForayAttendanceRuleDO rule = ruleMapper.selectEnabledRule();
        if (rule != null) {
            return rule;
        }
        // 本租户没有规则：退到全局默认行。跨租户查询必须显式忽略租户上下文，
        // 否则拦截器会把 tenant_id=0 过滤掉，永远查不到默认规则
        ForayAttendanceRuleDO global = TenantUtils.executeIgnore(ruleMapper::selectDefaultGlobalRule);
        if (global != null) {
            log.info("[getEffectiveRule][租户规则缺失，使用全局默认规则({})：{} 分钟/周]",
                    global.getId(), global.getRequiredMinutesPerWeek());
            return global;
        }
        log.warn("[getEffectiveRule][租户与全局规则都缺失，兜底每周 {} 分钟；请检查 foray_attendance_rule 种子数据]",
                FALLBACK_REQUIRED_MINUTES);
        return ForayAttendanceRuleDO.builder()
                .id(null)
                .name("fallback")
                .requiredMinutesPerWeek(FALLBACK_REQUIRED_MINUTES)
                .status(0)
                .remark("内置兜底（规则表为空）")
                .build();
    }

    @Override
    public int getRequiredMinutesPerWeek() {
        ForayAttendanceRuleDO rule = getEffectiveRule();
        Integer minutes = rule == null ? null : rule.getRequiredMinutesPerWeek();
        if (minutes == null || minutes <= 0) {
            log.warn("[getRequiredMinutesPerWeek][规则({}) 的周要求非法({})，兜底 {} 分钟]", rule == null ? null : rule.getId(),
                    minutes, FALLBACK_REQUIRED_MINUTES);
            return FALLBACK_REQUIRED_MINUTES;
        }
        return minutes;
    }

    @Override
    public void updateRule(ForayAttendanceRuleUpdateReqVO reqVO) {
        ForayAttendanceRuleDO rule = ruleMapper.selectById(reqVO.getId());
        if (rule == null) {
            throw exception(RULE_NOT_EXISTS);
        }
        if (reqVO.getRequiredMinutesPerWeek() != null && reqVO.getRequiredMinutesPerWeek() <= 0) {
            // 0 分钟门槛等于「人人自动达标」，这一定是配置错误而不是有意为之
            throw exception(RULE_REQUIRED_MINUTES_INVALID);
        }
        rule.setName(reqVO.getName());
        rule.setRequiredMinutesPerWeek(reqVO.getRequiredMinutesPerWeek());
        rule.setStatus(reqVO.getStatus() == null ? rule.getStatus() : reqVO.getStatus());
        rule.setRemark(reqVO.getRemark());
        ruleMapper.updateById(rule);
    }

    @Override
    public ForayAttendanceRuleDO getRule(Long id) {
        ForayAttendanceRuleDO rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw exception(RULE_NOT_EXISTS);
        }
        return rule;
    }

}
