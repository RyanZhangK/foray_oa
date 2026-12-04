package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 考勤规则 Mapper。
 *
 * <p>取规则要能跨租户退到 {@code tenant_id = 0} 的全局默认行，而框架的多租户拦截器会自动
 * 在 SQL 上拼 {@code tenant_id = 当前租户}，导致默认行永远查不到。所以这里单独写一条
 * 显式 SQL（{@link #selectDefaultGlobalRule}），并在 Service 层用
 * {@code TenantUtils.executeIgnore(...)} 包住调用——语义明确，不依赖拦截器的隐含行为。
 *
 * <p><b>档位选取不在 SQL 里做</b>：{@code applies_to = 'USERS' / 'DEPTS'} 的候选要靠目标表反查，
 * 「priority 最大 → 分钟内最大」两级排序也要能逐条解释（matchedBy 如实回报命中哪一行），
 * 拆成「SQL 取候选集 + Service 排序」比一条带 4 个 {@code ORDER BY} 的 JOIN 好排查得多。
 */
@Mapper
public interface ForayAttendanceRuleMapper extends BaseMapperX<ForayAttendanceRuleDO> {

    /**
     * 取本租户启用中的规则（多租户由框架自动过滤 tenant_id），按 id 升序取第一条。
     *
     * @deprecated 档位引入后「本租户第一条」不再是正确口径（{@code applies_to} / {@code priority} 都没参与），
     * 保留仅为兼容既有调用；生产取值改走
     * {@link #selectEnabledRules(Long, Collection)} + Service 的四级链路。
     */
    @Deprecated
    default ForayAttendanceRuleDO selectEnabledRule() {
        return selectOne(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getStatus, ForayAttendanceRuleDO.STATUS_ENABLE)
                .orderByAsc(ForayAttendanceRuleDO::getId)
                .last("LIMIT 1"));
    }

    /**
     * 取本租户<b>全部</b>启用中的规则（多租户由框架自动过滤 tenant_id）。
     *
     * @deprecated 默认档只认 {@code ALL} 规则，用 {@link #selectAllApplicableRules()}；
     * 这条会把 {@code USERS/DEPTS} 档也带回来，调用方再自己筛一遍等于两处判断。
     */
    @Deprecated
    default List<ForayAttendanceRuleDO> selectAllEnabledRules() {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getStatus, ForayAttendanceRuleDO.STATUS_ENABLE)
                // 排序只保证结果稳定（同等条件下 id 小者优先），真正的取舍在 Service 的 compareGrade
                .orderByDesc(ForayAttendanceRuleDO::getPriority)
                .orderByDesc(ForayAttendanceRuleDO::getRequiredMinutesPerWeek)
                .orderByAsc(ForayAttendanceRuleDO::getId));
    }

    /**
     * 取「适用于该用户」的<b>候选集</b>：本租户 status=0 且在
     * <ol>
     *   <li>本租户全部 {@code applies_to = 'ALL'} 的规则；</li>
     *   <li>{@code ruleIds} 中 {@code applies_to = 'USERS'} 的规则（{@code ruleIds} 由目标表按 USER 反查得到）；</li>
     *   <li>{@code ruleIds} 中 {@code applies_to = 'DEPTS'} 的规则（{@code ruleIds} 由目标表按部门链反查得到）。</li>
     * </ol>
     * 这里的 {@code ruleIds} 是<b>用户目标与部门目标合并后</b>的集合，具体属于哪一类由规则自身的
     * {@code applies_to} 决定——命中类型（{@code USER:12} / {@code DEPT:103}）在 Service 里按行如实回报。
     *
     * <p>{@code applies_to} 为 NULL 的旧行按 {@code 'ALL'} 处理，所以条件里要带上 {@code IS NULL}，
     * 否则加列前建的规则会整批从候选集里消失（结果是全员掉到兜底 1800）。
     *
     * @param userId      用户编号；{@code null} 时只按 {@code ALL} 取
     * @param targetRuleIds 目标表反查得到的规则编号集合，可为空
     */
    default List<ForayAttendanceRuleDO> selectEnabledRules(Long userId, Collection<Long> targetRuleIds) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getStatus, ForayAttendanceRuleDO.STATUS_ENABLE)
                .and(wrapper -> {
                    wrapper.isNull(ForayAttendanceRuleDO::getAppliesTo)
                            .or().eq(ForayAttendanceRuleDO::getAppliesTo, ForayAttendanceRuleDO.APPLIES_TO_ALL);
                    if (targetRuleIds != null && !targetRuleIds.isEmpty()) {
                        wrapper.or(nested -> nested
                                .in(ForayAttendanceRuleDO::getAppliesTo, List.of(
                                        ForayAttendanceRuleDO.APPLIES_TO_USERS,
                                        ForayAttendanceRuleDO.APPLIES_TO_DEPTS))
                                .in(ForayAttendanceRuleDO::getId, targetRuleIds));
                    }
                })
                .orderByDesc(ForayAttendanceRuleDO::getPriority)
                .orderByDesc(ForayAttendanceRuleDO::getRequiredMinutesPerWeek)
                .orderByAsc(ForayAttendanceRuleDO::getId));
    }

    /**
     * 取全局默认规则（{@code tenant_id = 0}）中 priority 最大、分钟内最大的一条。
     *
     * <p>手写 SQL 且显式带上 {@code tenant_id = 0}，调用处必须在外层忽略多租户，
     * 否则拦截器会再拼一次当前租户条件，把结果过滤成空。
     *
     * <p><b>为什么不是 {@code ORDER BY id ASC LIMIT 1}</b>：引入档位后全局库里可能有多条
     * {@code applies_to = 'ALL'} 的规则（历史遗留 + 新档位）。按 id 取第一条会取到「最早那条」，
     * 与用户上下文无关，也不符合「priority 大者优先、同 priority 取分钟大者」的档位口径。
     * 这里把两级排序下沉到 SQL，{@code id ASC} 只作为最后的稳定决胜（避免同分时结果随机）。
     *
     * <p>{@code applies_to} 为 NULL 视为 {@code 'ALL'}（加列前的旧行）。这里不用
     * {@code COALESCE(applies_to, 'ALL')}：{@code ORDER BY id ASC LIMIT 1} 之外再加函数会让
     * 索引彻底失效，而全局表只有个位数的行，直接写 {@code IS NULL OR =} 更好读。
     */
    @Select("SELECT * FROM foray_attendance_rule "
            + "WHERE tenant_id = 0 AND deleted = 0 AND status = 0 "
            + "AND (applies_to IS NULL OR applies_to = 'ALL') "
            + "ORDER BY COALESCE(priority, 0) DESC, COALESCE(required_minutes_per_week, 0) DESC, id ASC LIMIT 1")
    ForayAttendanceRuleDO selectDefaultGlobalRule();

    /**
     * 同租户「默认档」候选：本租户所有启用中的 {@code applies_to = 'ALL'} 规则（{@code tenant_id} 由
     * 框架拦截器按当前上下文拼接，本方法<b>不写任何租户字面量</b>）。
     *
     * <p>为什么要单独一条而不是复用 {@link #selectEnabledRules(Long, Collection)}：那条会把
     * {@code USERS/DEPTS} 命中行一起带回来，而「默认档」的语义是「不带用户上下文时看到的阈值」，
     * 只能由 {@code ALL} 规则回答。把两件事混在一个查询里，等于让调用方自己决定「哪些算默认」，
     * 迟早会出现两处判断不一致。
     */
    default List<ForayAttendanceRuleDO> selectAllApplicableRules() {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getStatus, ForayAttendanceRuleDO.STATUS_ENABLE)
                .and(wrapper -> wrapper.isNull(ForayAttendanceRuleDO::getAppliesTo)
                        .or().eq(ForayAttendanceRuleDO::getAppliesTo, ForayAttendanceRuleDO.APPLIES_TO_ALL))
                .orderByDesc(ForayAttendanceRuleDO::getPriority)
                .orderByDesc(ForayAttendanceRuleDO::getRequiredMinutesPerWeek)
                .orderByAsc(ForayAttendanceRuleDO::getId));
    }

    /**
     * 按档位键取编号（本租户，含已关闭的规则）。
     *
     * <p>档位键是稳定英文标识，语义上必须唯一：两条 {@code default} 会让「这条规则算哪个档」变成
     * 取决于行序的谜题。这里返回编号而不是 {@code boolean}，是为了让调用方能把「改自己」
     * 与「和别人撞了」区分开（{@code id} 相等时不算冲突）。
     */
    default Long selectIdByGrade(String grade) {
        ForayAttendanceRuleDO rule = selectOne(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .eq(ForayAttendanceRuleDO::getGrade, grade)
                .last("LIMIT 1"));
        return rule == null ? null : rule.getId();
    }

    /**
     * 取一行规则并<b>加行锁</b>（{@code SELECT ... FOR UPDATE}），用于「改规则 + 同步挂靠」的串行化。
     *
     * <p>为什么需要它：{@code replaceTargets} 是「读现有挂靠 → 算差异 → 删旧的、插新的」，
     * 两个请求在各自事务里都读到「目标不存在」，就都会 INSERT，后提交的那个撞唯一键
     * {@code uk_rule_target}，接口返回 500。事务的 {@code READ COMMITTED}（本项目的默认级别）
     * 只保证原子性，不保证这种「先查后写」的串行化。
     *
     * <p>锁的是<b>规则行</b>而不是挂靠表：粒度是「同一条规则」，不同规则之间并发互不影响；
     * 而所有会改这条规则挂靠的路径（{@code updateRule} / {@code deleteRule}）都会先经过这一行，
     * 所以它能覆盖到全部写入方。项目里没有 MySQL 驱动（走达梦/OpenGauss 等），
     * MP 的 {@code forUpdate()} 会拼出方言不一致的 SQL，这里直接写显式 SQL。
     *
     * <p>调用方必须已经在事务里（行锁在事务提交 / 回滚时释放）。
     *
     * @param id 规则编号
     * @return 规则行；不存在时为 {@code null}
     */
    @Select("SELECT * FROM foray_attendance_rule WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    ForayAttendanceRuleDO selectByIdForUpdate(@Param("id") Long id);

}