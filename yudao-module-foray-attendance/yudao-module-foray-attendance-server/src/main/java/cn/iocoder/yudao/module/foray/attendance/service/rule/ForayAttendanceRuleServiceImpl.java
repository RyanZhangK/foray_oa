package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleMapper;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleTargetMapper;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceWeekRespVO;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekService;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceRuleTargetTypeEnum;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_GRADE_DUPLICATED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_PREVIEW_UNAVAILABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_TARGET_INVALID;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_TARGET_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.ATTENDANCE_RULE_TARGET_CONFLICT_IN_ALL;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.RULE_NOT_EXISTS;

/**
 * 考勤规则 Service 实现。
 *
 * <h2>取值链路（{@code docs/dev/threshold-grades-spec.md} §5）</h2>
 * <ol>
 *   <li><b>候选集</b>：本租户 {@code status = 0} 的规则中，满足任一条件：
 *     <ul>
 *       <li>{@code applies_to = 'ALL'}；</li>
 *       <li>{@code applies_to = 'USERS'} 且存在 {@code target(USER, userId)}；</li>
 *       <li>{@code applies_to = 'DEPTS'} 且存在 {@code target(DEPT, d)}，{@code d ∈ {deptId 及其全部祖先}}。</li>
 *     </ul>
 *     注意「祖先」方向：规则挂在「研发部」，研发部子部门（前端组）的人也要命中，
 *     所以判据是「规则的目标部门是不是我的祖先之一」，而不是「我的子部门」。</li>
 *   <li><b>候选集非空</b>：取 {@code priority} 最大的一批 → 再取其中 {@code required_minutes_per_week} 最大者。
 *       两级比较缺一不可：只比 priority，同档不同分钟时结果取决于行序（不可复现）；
 *       只比分钟，priority 就失去意义。同 priority 取分钟大者是<b>有意</b>的宽松优先——
 *       两条同优先级规则同时命中时，不让用户因为「多挂了一条规则」而突然不达标。</li>
 *   <li><b>候选集为空</b>：退 {@code tenant_id = 0} 的全局 {@code ALL} 档（{@code selectDefaultGlobalRule}，
 *       同租户多条 ALL 规则时同样按 priority 大者 → 分钟内大者），{@code matchedBy = 'GLOBAL'}。</li>
 *   <li><b>再为空</b>：常量 {@code 1800}，{@code ruleId = 0}，{@code matchedBy = 'FALLBACK'}，打 warn。</li>
 * </ol>
 *
 * <h2>为什么部门链要显式传入 deptId</h2>
 * <p>{@code resolveForUser(userId, deptId)} 是纯取值函数：给定 userId + deptId 就一定能复现结论，
 * 不依赖调用此刻的 RPC 是否可用。{@code resolveForUser(userId)} 只是「自己补部门」的便捷形态，
 * 部门取不到时降级为只按 {@code ALL} / {@code USERS} 匹配并在 debug 日志里说明——
 * 一次 RPC 抖动不该让某个人掉到兜底 1800 分钟。
 *
 * <h2>取值必须是「可解释的」</h2>
 * <p>出问题时能直接看出结论用的是哪条规则、哪个数值、因为什么命中（{@link ForayAttendanceRuleResolution}）。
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

    /**
     * 规范化的档位选取规则，按优先级从高到低：
     * <ol>
     *   <li>{@code priority} 大者优先（空按 0）；</li>
     *   <li>同优先级 {@code required_minutes_per_week} 大者优先（空按 0）——宽松优先；</li>
     *   <li>再相同则 {@code id} 小者优先。</li>
     * </ol>
     * 第三级<b>不是业务口径</b>，只是让结果与数据库返回的行序无关：没有它，两条同分规则谁赢取决于
     * 执行计划，「昨天 1800、今天 1500」这种漂移会变成不可复现的谜题。
     */
    private static final Comparator<ForayAttendanceRuleDO> GRADE_ORDER =
            Comparator.comparingInt((ForayAttendanceRuleDO rule) -> nullToZero(rule.getPriority())).reversed()
                    .thenComparing(Comparator.comparingInt(
                            (ForayAttendanceRuleDO rule) -> nullToZero(rule.getRequiredMinutesPerWeek())).reversed())
                    .thenComparingLong(rule -> rule.getId() == null ? Long.MAX_VALUE : rule.getId());

    @Resource
    private ForayAttendanceRuleMapper ruleMapper;

    @Resource
    private ForayAttendanceRuleTargetMapper ruleTargetMapper;

    @Resource
    private DeptApi deptApi;

    @Resource
    private AdminUserApi adminUserApi;

    /**
     * 只有「效果预览」用它拼逐人周视图。用 {@code @Resource} 按类型注入而非构造注入，
     * 是为了不打破既有单测里直接 new / setAccessible 塞字段的写法。
     */
    @Resource
    private ForayAttendanceWeekService weekService;

    /** 变更重算入口：规则新增/修改/删除事务提交后做有界分批重算。可空（既有单测不注入）。 */
    @Resource
    private ForayAttendanceChangeRecalcService changeRecalcService;

    // ==================== 档位解析（生产路径） ====================

    @Override
    public ForayAttendanceRuleResolution resolveForUser(Long userId) {
        return resolveForUser(userId, resolveDeptId(userId));
    }

    @Override
    public ForayAttendanceRuleResolution resolveForUser(Long userId, Long deptId) {
        return doResolveForUser(userId, deptId, false);
    }

    /**
     * 取值链路的主实现。
     *
     * <p>{@code forceGlobal} 供管理端「不带用户上下文的效果预览」复用同一条链路：
     * 它必须看到的是<b>全局默认档</b>而不是「当前操作者所在租户的 ALL 档」，
     * 否则预览会把 admin 自己的租户规则当成所有人的基线。
     *
     * <h3>租户语义（与 sql 侧核对过的真实库一致）</h3>
     * <ul>
     *   <li>候选集用框架拦截器自动拼的 {@code tenant_id = 当前租户}，本类不写任何租户字面量；
     *       因此 {@code foray_attendance_rule_target} 里 {@code tenant_id DEFAULT 1} 与规则表的
     *       {@code tenant_id = 0} 全局档可以共存而互不污染。</li>
     *   <li>只有「退全局档」这一步是跨租户的：显式 {@code TenantUtils.executeIgnore} +
     *       SQL 里写死的 {@code tenant_id = 0}。两处都写明，是为了让「为什么这一步能越过租户」
     *       在代码里一眼可查，而不是依赖拦截器的隐含行为。</li>
     * </ul>
     */
    private ForayAttendanceRuleResolution doResolveForUser(Long userId, Long deptId, boolean forceGlobal) {
        if (forceGlobal) {
            return resolveGlobalOrDefault(userId, deptId, "forceGlobal");
        }
        // 1) 部门链（含自身）：规则挂在祖先部门上时，下级部门的人也要命中
        List<Long> deptChain = resolveDeptChain(deptId);
        // 2) 目标表反查：能挂到该用户 / 该部门链上的规则编号。USER 与 DEPT 两类合并成一份，
        //    具体归属哪一类由规则自身的 applies_to 决定（matchedBy 里如实回报）
        List<Long> userIdRules = userId == null ? List.of() : ruleTargetMapper.selectRuleIdsByUser(userId);
        List<Long> deptIdRules = ruleTargetMapper.selectRuleIdsByDepts(deptChain);
        Set<Long> targetRuleIds = new LinkedHashSet<>(userIdRules);
        targetRuleIds.addAll(deptIdRules);
        // 3) 候选集：本租户 status=0 且 (ALL | USERS 命中 | DEPTS 命中)
        List<ForayAttendanceRuleDO> candidates = ruleMapper.selectEnabledRules(userId, targetRuleIds);
        if (candidates != null && !candidates.isEmpty()) {
            ForayAttendanceRuleDO hit = pickBest(candidates);
            ForayAttendanceRuleResolution resolution = new ForayAttendanceRuleResolution(
                    minutesOf(hit, "resolveForUser"),
                    hit.getId() == null ? FALLBACK_RULE_ID : hit.getId(),
                    gradeOf(hit),
                    matchedBy(hit, userId, deptChain));
            log.debug("[resolveForUser][用户({}) 部门({}) 命中档位 ruleId={} grade={} matchedBy={} minutes={}]",
                    userId, deptId, resolution.ruleId(), resolution.grade(), resolution.matchedBy(),
                    resolution.minutes());
            return resolution;
        }
        // 4) 本租户无命中 → 全局默认档（tenant_id = 0 的 ALL 档）
        return resolveGlobalOrDefault(userId, deptId, "resolveForUser");
    }

    /**
     * 剩余两级兜底：全局默认档（{@code tenant_id = 0} 的 {@code ALL} 档）→ 常量
     * {@link #FALLBACK_REQUIRED_MINUTES}。
     *
     * <p>跨租户读取在这里被显式标注：{@code selectDefaultGlobalRule} 的 SQL 自带
     * {@code tenant_id = 0}，外层再 {@code executeIgnore} 让拦截器不加当前租户条件。
     * 只做其中一件都不行——只写 SQL 条件会被拦截器追加 {@code tenant_id = 当前租户} 而整行过滤掉；
     * 只忽略上下文就会读到别的租户的行。
     */
    private ForayAttendanceRuleResolution resolveGlobalOrDefault(Long userId, Long deptId, String scene) {
        ForayAttendanceRuleDO global = TenantUtils.executeIgnore(ruleMapper::selectDefaultGlobalRule);
        if (global != null) {
            ForayAttendanceRuleResolution resolution = new ForayAttendanceRuleResolution(
                    minutesOf(global, scene),
                    global.getId() == null ? FALLBACK_RULE_ID : global.getId(),
                    gradeOf(global),
                    ForayAttendanceRuleResolution.MATCHED_BY_GLOBAL);
            log.info("[{}][用户({}) 部门({}) 无命中档位，使用全局默认规则({})：{} 分钟/周]",
                    scene, userId, deptId, global.getId(), resolution.minutes());
            return resolution;
        }
        // 5) 常量兜底：规则表连全局档都没有（种子未执行 / 被误删）
        log.warn("[{}][用户({}) 部门({}) 本租户与全局规则都缺失，兜底每周 {} 分钟；"
                + "请检查 foray_attendance_rule 种子数据]", scene, userId, deptId, FALLBACK_REQUIRED_MINUTES);
        return new ForayAttendanceRuleResolution(FALLBACK_REQUIRED_MINUTES, FALLBACK_RULE_ID,
                ForayAttendanceRuleResolution.GRADE_FALLBACK, ForayAttendanceRuleResolution.MATCHED_BY_FALLBACK);
    }

    @Override
    public int getRequiredMinutesPerWeek(Long userId, Long deptId) {
        return resolveForUser(userId, deptId).minutes();
    }

    @Override
    public int getRequiredMinutesPerWeek(Long userId) {
        return resolveForUser(userId).minutes();
    }

    /**
     * 从候选集里挑一条：{@link #GRADE_ORDER} 的第一名。
     *
     * <p>用排序而不是两道 reduce，是因为「取 priority 最大的一批 → 再取分钟内最大者」本身就是
     * 两级排序；写成一次排序 + 取首个，比嵌套两遍循环少一倍的机会写错。
     */
    private static ForayAttendanceRuleDO pickBest(List<ForayAttendanceRuleDO> candidates) {
        List<ForayAttendanceRuleDO> sorted = new ArrayList<>(candidates);
        sorted.sort(GRADE_ORDER);
        return sorted.get(0);
    }

    /**
     * 命中原因。<b>必须如实</b>：
     * <ul>
     *   <li>{@code 'ALL'}：规则是 {@code applies_to = 'ALL'}（或加列前的 NULL）；</li>
     *   <li>{@code 'USER:12'}：规则是 {@code 'USERS'} 且目标表里挂了该用户；</li>
     *   <li>{@code 'DEPT:103'}：规则是 {@code 'DEPTS'} 且目标表里挂了部门链上的某个部门。</li>
     * </ul>
     * 若数据自相矛盾（例如 {@code applies_to = 'USERS'} 但目标表里既没有该用户也没有部门），
     * 不可能出现在候选集里，这里按 {@code applies_to} 给一个最接近的答案并保留 id 形态，绝不留空。
     */
    private String matchedBy(ForayAttendanceRuleDO rule, Long userId, List<Long> deptChain) {
        String appliesTo = appliesToOf(rule);
        if (ForayAttendanceRuleDO.APPLIES_TO_ALL.equals(appliesTo)) {
            return ForayAttendanceRuleResolution.MATCHED_BY_ALL;
        }
        if (ForayAttendanceRuleDO.APPLIES_TO_USERS.equals(appliesTo)) {
            return ForayAttendanceRuleResolution.matchedBy(ForayAttendanceRuleTargetDO.TARGET_TYPE_USER, userId);
        }
        // DEPTS：回到部门链上找出<b>真正挂了这条规则</b>的那个部门，让「为什么命中」可核对。
        //
        // 这里必须逐部门反查，不能用合并后的 deptIdRules 判位：deptIdRules 是「整条链命中过哪些规则」，
        // 只要规则挂在任意一个祖先上就包含它，若沿链从「自身」开始判断，会一律回报成用户自己的部门
        // （DEPT:300 而不是 DEPT:200）——结论对、原因错，正是这类「看起来没错」的 bug 最难排查。
        // 顺序从近到远：同一规则同时挂在自身和祖先上时，报最近的部门更符合直觉。
        for (Long candidateDeptId : deptChain) {
            if (rule.getId() != null
                    && ruleTargetMapper.selectRuleIdsByDepts(List.of(candidateDeptId)).contains(rule.getId())) {
                return ForayAttendanceRuleResolution.matchedBy(ForayAttendanceRuleTargetDO.TARGET_TYPE_DEPT,
                        candidateDeptId);
            }
        }
        // 数据自相矛盾（规则在候选集里却反查不到部门）：仍给出 id 形态，不留空
        return ForayAttendanceRuleResolution.matchedBy(ForayAttendanceRuleTargetDO.TARGET_TYPE_DEPT,
                deptChain.isEmpty() ? null : deptChain.get(0));
    }

    /**
     * 规则的 {@code applies_to}，空值按 {@code 'ALL'}（加列之前的旧行全是全员规则）。
     */
    private static String appliesToOf(ForayAttendanceRuleDO rule) {
        return rule.getAppliesTo() == null || rule.getAppliesTo().isBlank()
                ? ForayAttendanceRuleDO.APPLIES_TO_ALL : rule.getAppliesTo();
    }

    /**
     * 规则的 {@code grade}，空值按 {@code 'default'}（不加列之前的旧行都是默认档）。
     */
    private static String gradeOf(ForayAttendanceRuleDO rule) {
        return rule.getGrade() == null || rule.getGrade().isBlank()
                ? ForayAttendanceRuleDO.GRADE_DEFAULT : rule.getGrade();
    }

    /**
     * 规则的分钟数；非法（空 / 非正）时兜底 {@link #FALLBACK_REQUIRED_MINUTES} 并打 warn。
     *
     * <p>{@code updateRule} 已经禁止把分钟写成 0，能走到这里说明是种子数据 / 手工 SQL 弄脏的，
     * 必须留痕——否则「人人自动达标」会变成一次静默的口径事故。
     */
    private static int minutesOf(ForayAttendanceRuleDO rule, String scene) {
        Integer minutes = rule.getRequiredMinutesPerWeek();
        if (minutes == null || minutes <= 0) {
            log.warn("[{}][规则({}) 的周要求非法({})，兜底 {} 分钟]", scene,
                    rule.getId(), minutes, FALLBACK_REQUIRED_MINUTES);
            return FALLBACK_REQUIRED_MINUTES;
        }
        return minutes;
    }

    /**
     * 取该用户的部门编号。取不到（用户不存在 / RPC 失败）返回 {@code null}，由调用链路按「无部门」处理。
     */
    private Long resolveDeptId(Long userId) {
        if (userId == null) {
            return null;
        }
        try {
            AdminUserRespDTO user = adminUserApi.getUser(userId).getCheckedData();
            return user == null ? null : user.getDeptId();
        } catch (Exception ex) {
            // 部门只是一个「多命中一条 DEPTS 规则」的机会，丢了不该让整个结算失败
            log.debug("[resolveDeptId][用户({}) 取部门失败，按无部门处理：{}]", userId, ex.getMessage());
            return null;
        }
    }

    /**
     * 部门链 = {@code [deptId]} ∪ 全部祖先部门。
     *
     * <p>{@code DeptApi#getParentDeptList} <b>不含自身</b>，所以自身要单独补进来——
     * 规则直接挂在用户所在部门上时，漏掉自身就永远命不中。
     */
    private List<Long> resolveDeptChain(Long deptId) {
        if (deptId == null) {
            return List.of();
        }
        List<Long> chain = new ArrayList<>();
        chain.add(deptId);
        try {
            List<DeptRespDTO> parents = deptApi.getParentDeptList(deptId).getCheckedData();
            if (parents != null) {
                for (DeptRespDTO parent : parents) {
                    if (parent != null && parent.getId() != null && !chain.contains(parent.getId())) {
                        chain.add(parent.getId());
                    }
                }
            }
        } catch (Exception ex) {
            // 祖先链取不到时只失去 DEPTS 命中机会：至少「自身部门」这条还在，行为可预期
            log.debug("[resolveDeptChain][部门({}) 取祖先链失败，只按自身部门匹配：{}]", deptId, ex.getMessage());
        }
        return chain;
    }

    // ==================== 默认档（不带用户上下文） ====================

    @Override
    public ForayAttendanceRuleDO getEffectiveRule() {
        // 默认档只认本租户的 ALL 规则（USERS/DEPTS 离开用户上下文就没意义），
        // 多条时按与档位解析同一套「priority 大者 → 分钟内大者」取一条
        List<ForayAttendanceRuleDO> allRules = ruleMapper.selectAllApplicableRules();
        if (allRules != null && !allRules.isEmpty()) {
            return pickBest(allRules);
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
                .grade(ForayAttendanceRuleDO.GRADE_DEFAULT)
                .appliesTo(ForayAttendanceRuleDO.APPLIES_TO_ALL)
                .priority(0)
                .requiredMinutesPerWeek(FALLBACK_REQUIRED_MINUTES)
                .status(ForayAttendanceRuleDO.STATUS_ENABLE)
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

    // ==================== 维护 ====================
    //
    // 注意实现来源（docs/dev/threshold-grades-api-contract.md §5）：
    // createRule / updateRule(SaveReqVO) / deleteRule / getRuleList / getEffectPreview 归 be-api 实现；
    // 本分支先冻结签名，默认实现直接抛 UnsupportedOperationException。
    // 为什么不在接口上写 default 方法返回空值：编译能过、运行静默成功的事故（例如「删除成功但没删」）
    // 比一次明确的 500 难查一百倍。

    /**
     * 按编号取档位，取不到返回 {@code null}（接口已声明）。
     *
     * <p>刻意<b>不</b>抛 {@code RULE_NOT_EXISTS}：调用方主要是「解释历史快照」这类读路径，
     * 规则被删掉是常态，抛异常会让一条正常的历史记录查不出来。需要「必须存在」语义的地方
     * （update / delete）在调用处各自判空并抛对应错误码。
     */
    @Override
    public ForayAttendanceRuleDO getRule(Long id) {
        return id == null ? null : ruleMapper.selectById(id);
    }

    /**
     * 新建档位。
     *
     * <p>{@code id} 必须为空：DTO 里带了 id 说明前端把「编辑」误发到了 POST，静默忽略会变成
     * 「保存成功但没改对」，直接拒掉比事后排查便宜。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createRule(ForayAttendanceRuleSaveReqVO reqVO) {
        validateRuleSaveReqVO(null, reqVO);
        ForayAttendanceRuleDO rule = ForayAttendanceRuleDO.builder()
                .name(reqVO.getName().trim())
                .grade(normalizeGrade(reqVO.getGrade()))
                .requiredMinutesPerWeek(reqVO.getRequiredMinutesPerWeek())
                .appliesTo(normalizeAppliesTo(reqVO.getAppliesTo()))
                .priority(reqVO.getPriority() == null ? 0 : reqVO.getPriority())
                .status(reqVO.getStatus() == null ? ForayAttendanceRuleDO.STATUS_ENABLE : reqVO.getStatus())
                .remark(reqVO.getRemark())
                .build();
        ruleMapper.insert(rule);
        replaceTargets(rule.getId(), rule.getAppliesTo(), reqVO.getTargets());
        log.info("[createRule][新建档位({}) grade={} appliesTo={} minutes={}]", rule.getId(), rule.getGrade(),
                rule.getAppliesTo(), rule.getRequiredMinutesPerWeek());
        recalcAfterRuleChange();
        return rule.getId();
    }

    /**
     * 全量覆盖更新。
     *
     * <p><b>不追溯</b>：已结算快照里存的是当时的阈值，改规则只影响之后的结算——这是
     * {@code foray_attendance_weekly_summary} 同时存 {@code rule_id} + 阈值的意义。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateRule(ForayAttendanceRuleSaveReqVO reqVO) {
        // P1-1：先锁住规则行再读挂靠（见 ForayAttendanceRuleMapper#selectByIdForUpdate 的说明）。
        // replaceTargets 是「先查后写」：不锁的话两个并发请求都读到「目标不存在」就都 INSERT，
        // 后提交的撞 uk_rule_target，接口直接 500。事务只保证原子性，不保证这种竞态。
        // 锁粒度是单条规则：不同规则的并发互不影响。
        ForayAttendanceRuleDO exists = ruleMapper.selectByIdForUpdate(reqVO.getId());
        if (exists == null) {
            throw exception(ATTENDANCE_RULE_NOT_EXISTS);
        }
        validateRuleSaveReqVO(reqVO.getId(), reqVO);
        ForayAttendanceRuleDO update = ForayAttendanceRuleDO.builder()
                .id(exists.getId())
                .name(reqVO.getName().trim())
                .grade(normalizeGrade(reqVO.getGrade()))
                .requiredMinutesPerWeek(reqVO.getRequiredMinutesPerWeek())
                .appliesTo(normalizeAppliesTo(reqVO.getAppliesTo()))
                .priority(reqVO.getPriority() == null ? 0 : reqVO.getPriority())
                .status(reqVO.getStatus() == null ? ForayAttendanceRuleDO.STATUS_ENABLE : reqVO.getStatus())
                .remark(reqVO.getRemark())
                .build();
        ruleMapper.updateById(update);
        replaceTargets(exists.getId(), update.getAppliesTo(), reqVO.getTargets());
        log.info("[updateRule][更新档位({}) grade={} appliesTo={} minutes={} priority={}]", exists.getId(),
                update.getGrade(), update.getAppliesTo(), update.getRequiredMinutesPerWeek(), update.getPriority());
        recalcAfterRuleChange();
    }

    /**
     * 删除档位。
     *
     * <p>默认档（{@code grade='default'} 且 {@code appliesTo='ALL'}）拒绝删除：它是「不带用户上下文时
     * 看到的阈值」，删掉之后 {@code getEffectiveRule()} 只能掉到全局档或常量兜底，
     * 而这两条都不会出现在档位列表里——管理端会看到「一条规则都没有，但阈值还在」。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRule(Long id) {
        // 与 updateRule 共用同一把行锁：删除会连带删挂靠行，不能让并发的「改挂靠」读到半途状态
        ForayAttendanceRuleDO rule = ruleMapper.selectByIdForUpdate(id);
        if (rule == null) {
            throw exception(ATTENDANCE_RULE_NOT_EXISTS);
        }
        if (ForayAttendanceRuleDO.GRADE_DEFAULT.equals(gradeOf(rule))
                && ForayAttendanceRuleDO.APPLIES_TO_ALL.equals(appliesToOf(rule))) {
            throw exception(ATTENDANCE_RULE_DEFAULT_CANNOT_DELETE);
        }
        ruleMapper.deleteById(id);
        // 挂靠行跟着规则走：规则没了，残留的 target 行会变成永远不会命中的孤儿。
        // 挂靠表是物理删除（见 ForayAttendanceRuleTargetMapper 的类注释），这条 DELETE 是真删，
        // 不会在表里留下 deleted = 1 的残行——留了的话同一个人再次挂到同名规则上时，
        // 唯一键 (tenant_id, rule_id, target_type, target_id) 会把新的插入顶掉。
        ruleTargetMapper.deleteByRuleId(id);
        log.info("[deleteRule][删除档位({}) grade={}]", id, rule.getGrade());
        recalcAfterRuleChange();
    }

    /**
     * 全部档位（含挂靠）。
     *
     * <p>返回的是 DO 列表而不是 VO：{@code targetName} 要查用户/部门，属于表现层关心的事，
     * 由 Controller 侧 Convert 补齐——Service 不该为了显示而多打两次 RPC。
     */
    @Override
    public List<ForayAttendanceRuleDO> getRuleList() {
        return ruleMapper.selectList(new LambdaQueryWrapperX<ForayAttendanceRuleDO>()
                .orderByDesc(ForayAttendanceRuleDO::getPriority)
                .orderByAsc(ForayAttendanceRuleDO::getId));
    }

    /**
     * 效果预览：按现在的档位算一遍，看「谁与当初结算的结论不一样」。
     *
     * <p><b>口径</b>（几条，前端文案直接依赖）：
     * <ol>
     *   <li>{@code rows.metRequired}：{@code workedMinutes >= requiredMinutes}，{@code requiredMinutes}
     *       是<b>按请假折算后</b>的实际阈值；</li>
     *   <li>{@code rows.metRequiredBefore}：<b>已结算快照</b>里的结论，仅在
     *       {@code week.settled == true} 时有值，<b>未结算时为 null</b>。它不是「改动前的配置」——
     *       预览接口在保存之后调用，方法内拿不到改前的阈值；</li>
     *   <li>{@code summary.metAbove1800}：固定参照线 1800 分钟，<b>不随档位变</b>——它回答的是
     *       「有多少人按老口径（30 小时）能达标」，给运营一个可跨版本对比的锚点；</li>
     *   <li>{@code summary.changedFromCurrent}：已结算快照结论与现算结论<b>不一致</b>的人数，
     *       只统计已结算（有对照基准）的人；</li>
     *   <li>{@code summary.baselineAvailable} / {@code baselineUsers}：本周有没有对照基准、有多少人。
     *       没人结算过时 {@code changedFromCurrent} 按定义就是 0，<b>不能</b>让前端把
     *       「没有基准」和「没人变」当成一回事；</li>
     *   <li>{@code rows.error}：单个人拼装失败时置 true 并带上 {@code errorMessage}，
     *       该行数值<b>不可信</b>，不能按「0 分钟出勤」展示。</li>
     * </ol>
     *
     * <p>逐人结果复用 {@link ForayAttendanceWeekService#buildWeekView}：预览与周视图必须同口径，
     * 否则「预览说达标、点开周视图说不达标」会变成不可解释的矛盾。
     *
     * <p><b>已知性能问题（未在本分支解决）</b>：{@code buildWeekView} 是按单人的接口，
     * 每个用户要 4~5 次 SQL，{@code resolveForUser} 每命中一个 {@code DEPTS} 档位还会按部门链各查一次挂靠，
     * 部门名虽然已经收敛成一次批量，但整体仍是 O(人数) 次查询。彻底解决需要
     * {@code service/week} 提供批量拼装入口（现有 {@code buildWeekViews} 是 private 的），
     * 超出本分支的修改范围，已在交付说明里作为后续项列出。
     */
    @Override
    public ForayAttendanceRuleEffectPreviewRespVO getEffectPreview(LocalDate weekStart) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(
                weekStart == null ? LocalDate.now(ForayAttendanceCalculator.ZONE) : weekStart);
        List<AdminUserRespDTO> users = listPreviewUsers();
        List<ForayAttendanceRuleEffectPreviewRespVO.Row> rows = new ArrayList<>(users.size());
        int metAbove1800 = 0;
        int changedFromCurrent = 0;
        int baselineUsers = 0;
        List<Long> failedUsers = new ArrayList<>();
        for (AdminUserRespDTO user : users) {
            String weekError = null;
            ForayAttendanceWeekRespVO week;
            try {
                week = weekService.buildWeekView(user.getId(), start);
            } catch (Exception ex) {
                // 单人失败不能拖垮整页；但也绝不能被当成「0 分钟出勤」——
                // 那会让运营看到一个假的「这个人本周一天没来」，从而对阈值做出错误决策。
                log.warn("[getEffectPreview][用户({}) 周({}) 拼装周视图失败，标记为 error 行：{}]",
                        user.getId(), start, ex.getMessage());
                week = null;
                weekError = "拼装周视图失败: " + ex.getMessage();
            }
            if (weekError != null) {
                failedUsers.add(user.getId());
                rows.add(buildErrorRow(user, weekError));
                continue;
            }
            int workedMinutes = week == null || week.getWorkedMinutes() == null ? 0 : week.getWorkedMinutes();
            // 用 resolveForUser 而不是读 week.getRequiredMinutesPerWeek()：后者是快照态（可能已结算过），
            // 预览要回答的是「按现在库里的配置，这个人会被要求多少」，必须是实时解析结果。
            ForayAttendanceRuleResolution resolution = resolveForUser(user.getId(), user.getDeptId());
            int baseMinutes = resolution.minutes();
            int leaveWorkdays = week == null || week.getLeaveWorkdays() == null ? 0 : week.getLeaveWorkdays();
            int requiredMinutes = ForayAttendanceWeekServiceImpl.effectiveMinutesOf(baseMinutes,
                    week == null ? List.of() : week.getLeaveDates(), start);
            boolean met = workedMinutes >= requiredMinutes;
            if (workedMinutes >= ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES) {
                metAbove1800++;
            }
            // 对照基准只有一种来源：该周已结算的快照。未结算的周没有「当时的结论」可比，
            // metRequiredBefore 必须是 null（不能填 false）——填 false 会让前端把每个人
            // 都算成「原本不达标、现在达标」，凭空多出一批「翻转」。
            Boolean metBefore = null;
            if (week != null && Boolean.TRUE.equals(week.getSettled())) {
                baselineUsers++;
                metBefore = Boolean.TRUE.equals(week.getMetRequired());
                if (met != metBefore) {
                    changedFromCurrent++;
                }
            }
            Long deptId = user.getDeptId();
            String deptName = "";
            rows.add(ForayAttendanceRuleEffectPreviewRespVO.Row.builder()
                    .userId(user.getId())
                    .nickname(user.getNickname())
                    .deptId(deptId)
                    .deptName(deptName)
                    .grade(resolution.grade())
                    .matchedBy(resolution.matchedBy())
                    .requiredMinutes(requiredMinutes)
                    .baseRequiredMinutes(baseMinutes)
                    .leaveWorkdays(leaveWorkdays)
                    .workedMinutes(workedMinutes)
                    .metRequired(met)
                    .metRequiredBefore(metBefore)
                    .error(false)
                    .build());
        }
        fillDeptNames(rows);
        return ForayAttendanceRuleEffectPreviewRespVO.builder()
                .weekStartDate(start)
                .rows(rows)
                .summary(ForayAttendanceRuleEffectPreviewRespVO.Summary.builder()
                        .total(rows.size())
                        .metAbove1800(metAbove1800)
                        .changedFromCurrent(changedFromCurrent)
                        .baselineAvailable(baselineUsers > 0)
                        .baselineUsers(baselineUsers)
                        .errorUsers(failedUsers.size())
                        .failedUsers(failedUsers)
                        .build())
                .build();
    }

    /**
     * 一次批量取所有部门的名称，回填到每一行。
     *
     * <p>原来这里用 {@code computeIfAbsent} 按部门惰性查：人一多就是每个部门一次 RPC（审查实测
     * 100 人 ≈ 100 次 dept RPC）。部门名是纯展示字段，一次 {@code getDeptList(ids)} 就够，
     * 查不到（部门已删）保持 null，由前端显示「—」。
     */
    private void fillDeptNames(List<ForayAttendanceRuleEffectPreviewRespVO.Row> rows) {
        Set<Long> deptIds = new LinkedHashSet<>();
        for (ForayAttendanceRuleEffectPreviewRespVO.Row row : rows) {
            if (row.getDeptId() != null) {
                deptIds.add(row.getDeptId());
            }
        }
        if (deptIds.isEmpty()) {
            return;
        }
        Map<Long, String> deptNameMap = new HashMap<>();
        try {
            List<DeptRespDTO> depts = nullSafeList(deptApi.getDeptList(deptIds).getCheckedData());
            for (DeptRespDTO dept : depts) {
                deptNameMap.put(dept.getId(), dept.getName());
            }
        } catch (Exception ex) {
            // 部门名只是展示字段：取不到不该让整页预览 500，打 warn 后显示 null
            log.warn("[fillDeptNames][批量取部门名失败，部门名按空展示：{}]", ex.getMessage());
            return;
        }
        for (ForayAttendanceRuleEffectPreviewRespVO.Row row : rows) {
            if (row.getDeptId() != null) {
                row.setDeptName(deptNameMap.get(row.getDeptId()));
            }
        }
    }

    /**
     * 拼装一条「该用户预览失败」的行：数值全部留空，只带 userId / nickname / deptId 与错误摘要。
     *
     * <p>为什么不填 0：0 分钟出勤是一个有意义的结论（「本周没打卡」），
     * 与「算不出来」混用会让运营对着 0 分钟的数据去调阈值。
     */
    private ForayAttendanceRuleEffectPreviewRespVO.Row buildErrorRow(AdminUserRespDTO user, String error) {
        return ForayAttendanceRuleEffectPreviewRespVO.Row.builder()
                .userId(user.getId())
                .nickname(user.getNickname())
                .deptId(user.getDeptId())
                .error(true)
                .errorMessage(error)
                .build();
    }

    // ==================== 维护辅助 ====================

    /**
     * 校验：档位键唯一、ALL 不能带挂靠、挂靠类型合法且目标存在。
     *
     * <p>这些判断都放在 Service 而不是 VO 的注解上：它们要查库 / 跨字段，Bean Validation 做不了，
     * 硬塞进 VO 只会得到一个「校验看起来有、其实没生效」的假象。
     *
     * <p>挂靠校验是<b>写入数据库前的最后一道闸</b>：{@code @InEnum} 只拦 REST 入口，
     * {@code "user"} / {@code "USER "} / 不存在的 userId 从 Job、迁移脚本、内部调用进来时
     * 会变成一个永远不命中的孤儿挂靠——规则看着挂了三个人，实际谁都不匹配。
     * 挂靠类型一律 {@code trim()} 后按白名单归一成 {@code USER} / {@code DEPT} 落库。
     */
    private void validateRuleSaveReqVO(Long id, ForayAttendanceRuleSaveReqVO reqVO) {
        String grade = normalizeGrade(reqVO.getGrade());
        Long sameGradeId = ruleMapper.selectIdByGrade(grade);
        if (sameGradeId != null && !sameGradeId.equals(id)) {
            throw exception(ATTENDANCE_RULE_GRADE_DUPLICATED);
        }
        String appliesTo = normalizeAppliesTo(reqVO.getAppliesTo());
        boolean hasTargets = reqVO.getTargets() != null && !reqVO.getTargets().isEmpty();
        if (ForayAttendanceRuleDO.APPLIES_TO_ALL.equals(appliesTo) && hasTargets) {
            throw exception(ATTENDANCE_RULE_TARGET_CONFLICT_IN_ALL);
        }
        normalizeTargets(reqVO.getTargets());
    }

    /**
     * 规范化并校验挂靠列表：类型白名单归一 + 目标存在性批量校验（一次查询，不逐条查）。
     *
     * <p>直接<b>原地改写</b> {@code reqVO.targets}：调用方随后落库用的就是归一后的值，
     * 避免「校验用一套、落库用另一套」导致 {@code targetType} 大小写不一致却不命中。
     *
     * @return 去重后的挂靠列表，顺序与提交一致
     */
    List<ForayAttendanceRuleSaveReqVO.Target> normalizeTargets(List<ForayAttendanceRuleSaveReqVO.Target> targets) {
        if (targets == null || targets.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        Map<String, Long> missingUsers = new LinkedHashMap<>();
        Map<String, Long> missingDepts = new LinkedHashMap<>();
        for (ForayAttendanceRuleSaveReqVO.Target target : targets) {
            if (target == null) {
                continue;
            }
            String rawType = trimToNull(target.getTargetType());
            // 白名单比对必须走枚举常量本身，不能用 equalsIgnoreCase：
            // "user"/"USER "/"USER\t" 这类只在大小写或空白上有差异的写法能通过 equalsIgnoreCase，
            // 却又和落库值不相等，最终变成一条永不命中的孤儿挂靠。这里只认精确值。
            String type = rawType != null && ForayAttendanceRuleTargetTypeEnum.USER.getTargetType().equals(rawType)
                    ? ForayAttendanceRuleTargetTypeEnum.USER.getTargetType()
                    : rawType != null && ForayAttendanceRuleTargetTypeEnum.DEPT.getTargetType().equals(rawType)
                    ? ForayAttendanceRuleTargetTypeEnum.DEPT.getTargetType()
                    : null;
            if (type == null) {
                // 明确报出非法值：只说「挂了非法目标」会让调用方猜是哪一个类型写错了
                throw exception(ATTENDANCE_RULE_TARGET_INVALID,
                        target.getTargetType(), Arrays.toString(ForayAttendanceRuleTargetTypeEnum.VALUES));
            }
            if (target.getTargetId() == null) {
                throw exception(ATTENDANCE_RULE_TARGET_NOT_EXISTS, type, null);
            }
            if (!seen.add(type + ":" + target.getTargetId())) {
                // 同一次提交里重复挂同一个人：唯一键会炸掉整个事务，先去重
                continue;
            }
            target.setTargetType(type);
            if (ForayAttendanceRuleTargetTypeEnum.USER.getTargetType().equals(type)) {
                missingUsers.put(String.valueOf(target.getTargetId()), target.getTargetId());
            } else {
                missingDepts.put(String.valueOf(target.getTargetId()), target.getTargetId());
            }
        }
        validateTargetsExist(ForayAttendanceRuleTargetTypeEnum.USER, missingUsers.values());
        validateTargetsExist(ForayAttendanceRuleTargetTypeEnum.DEPT, missingDepts.values());
        return targets;
    }

    /**
     * 批量校验挂靠目标是否存在——每种类型<b>一次</b>查询，不按挂靠行循环。
     *
     * <p>不用 {@code AdminUserApi#validateUserList}：它一次只报一个错误码、拿不到「是哪个 id 缺了」，
     * 而且会在第一个缺失 id 上中断；这里要的是「把缺失的 id 原样报给前端，让它把对应那几行标红」。
     */
    private void validateTargetsExist(ForayAttendanceRuleTargetTypeEnum type, Collection<Long> ids) {
        // 空集合直接返回：不发 RPC。这同时是白名单校验的「先手」——非法类型在 normalizeTargets
        // 里就已经抛掉了，走到这里的 id 一定是合法类型的。
        if (ids == null || ids.isEmpty()) {
            return;
        }
        Set<Long> existing = new LinkedHashSet<>();
        if (type == ForayAttendanceRuleTargetTypeEnum.USER) {
            for (AdminUserRespDTO user : nullSafeList(adminUserApi.getUserList(ids).getCheckedData())) {
                existing.add(user.getId());
            }
        } else {
            for (DeptRespDTO dept : nullSafeList(deptApi.getDeptList(ids).getCheckedData())) {
                existing.add(dept.getId());
            }
        }
        for (Long id : ids) {
            if (!existing.contains(id)) {
                throw exception(ATTENDANCE_RULE_TARGET_NOT_EXISTS, type.getTargetType(), id);
            }
        }
    }

    /**
     * 当前登录人编号（字符串）；未登录（定时任务、单测）时返回 {@code null}，不伪造一个 creator。
     */
    private static String loginUserIdOrNull() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return userId == null ? null : userId.toString();
    }

    /**
     * 挂靠行同步：<b>按差异只增删变化的行</b>，不整表重建。
     *
     * <p>为什么不用「先删后插」：
     * <ol>
     *   <li>删掉再插会换掉主键，任何按 target 行 id 的外部引用（审计、后续关联表）都会断；</li>
     *   <li>整表重建在并发保存同一条规则时容易撞唯一键，虽然事务能回滚，但会让一次完全没变的保存失败；</li>
     *   <li>只动变化的行，SQL 次数与「改了几条挂靠」成正比，而不是与「这条规则有多少挂靠」成正比。</li>
     * </ol>
     *
     * <p><b>删除是物理删除</b>（{@code deleteByIdSet}）：「加 → 删 → 加 → 删」必须能无限次成功。
     * 这套流程以前走 MP 逻辑删除（{@code UPDATE ... SET deleted = 1}），第二次删除就会撞
     * 唯一键 {@code uk_rule_target} 里残留的 {@code deleted = 1} 旧行，接口直接 500。
     * 根因与修法见 {@code ForayAttendanceRuleTargetMapper} 类注释。
     *
     * <p>配合方法级 {@code @Transactional}：insert 失败时删除已经发生也会一起回滚，
     * 不会出现「挂靠清空、规则已改」的中间态。
     *
     * <p><b>并发安全靠调用方的行锁，不靠这里</b>：差分增删只解决了「内容没变的重复保存」，
     * 解决不了「两个请求同时判断不存在、同时 INSERT」——后者需要 {@code updateRule} 开头那条
     * {@code SELECT ... FOR UPDATE} 把同一条规则的写入串行化（P1-1）。本方法是 private，
     * 只能从 {@code updateRule} / {@code createRule} 进来，两处都在事务内且规则行已被锁。
     *
     * <p>{@code appliesTo='ALL'} 时挂靠必然为空（上方已校验），这里再兜一次是为了防止调用方绕过校验。
     */
    private void replaceTargets(Long ruleId, String appliesTo, List<ForayAttendanceRuleSaveReqVO.Target> targets) {
        Set<String> desired = new LinkedHashSet<>();
        if (!ForayAttendanceRuleDO.APPLIES_TO_ALL.equals(appliesTo) && targets != null) {
            for (ForayAttendanceRuleSaveReqVO.Target target : targets) {
                if (target == null || target.getTargetId() == null || target.getTargetType() == null) {
                    continue;
                }
                desired.add(target.getTargetType().trim().toUpperCase() + ":" + target.getTargetId());
            }
        }
        List<ForayAttendanceRuleTargetDO> existing = ruleTargetMapper.selectListByRuleId(ruleId);
        Set<String> existingKeys = new LinkedHashSet<>();
        List<Long> removedIds = new ArrayList<>();
        for (ForayAttendanceRuleTargetDO row : existing) {
            String key = row.getTargetType() == null ? null
                    : row.getTargetType().trim().toUpperCase() + ":" + row.getTargetId();
            if (key == null) {
                continue;
            }
            existingKeys.add(key);
            if (!desired.contains(key)) {
                removedIds.add(row.getId());
            }
        }
        // 被移除的挂靠一次 IN 删完（物理删除，见 Mapper 类注释）：
        // 换一批人时「删 20 加 20」只该有 1 条 DELETE + N 条 INSERT，而不是 40 次往返。
        // 没有要删的行就不发 SQL：保存时什么都没删是常态（改个名字、只加人），
        // 一条 `DELETE ... WHERE rule_id = ? AND id IN ()` 就算 Mapper 兜住了也是白跑一趟，
        // 更讨嫌的是它会让「本轮没删任何行」这件事在日志和链路追踪里显示成一次失败/空操作。
        if (!removedIds.isEmpty()) {
            ruleTargetMapper.deleteByIdSet(ruleId, removedIds);
        }
        for (String key : desired) {
            if (existingKeys.contains(key)) {
                continue;
            }
            int split = key.indexOf(':');
            // 审计字段必须在这里显式给：框架的 DefaultDBFieldHandler.insertFill 第一行是
            // `instanceof BaseDO`，而本 DO 为了物理删除刻意不继承 BaseDO（见其类注释），
            // 于是 @TableField(fill = ...) 拿到的是 null，落库直接报
            // Column 'create_time' cannot be null。create_time / update_time 是 NOT NULL。
            // creator / updater 允许 NULL（未登录场景），只在有登录人时填。
            LocalDateTime now = LocalDateTime.now();
            ruleTargetMapper.insert(ForayAttendanceRuleTargetDO.builder()
                    .ruleId(ruleId)
                    .targetType(key.substring(0, split))
                    .targetId(Long.valueOf(key.substring(split + 1)))
                    .createTime(now)
                    .updateTime(now)
                    .creator(loginUserIdOrNull())
                    .updater(loginUserIdOrNull())
                    .build());
        }
    }

    /**
     * 预览人员范围：全部<b>开启</b>的用户（{@code status = 0}）。
     *
     * <p>不用分页：内测规模是十几个人，一次全量拉回来比翻页更简单也更快；真到几千人时
     * 这里会变成性能热点，届时改成「按部门分页 + 前端分批请求」而不是在这里加 LIMIT
     * （加了 LIMIT 就是在骗人：预览说「共 100 人」而实际有 3000 人）。
     *
     * <p><b>失败必须抛出</b>：以前这里吞异常返回空列表，结果是预览页显示「共 0 人」——
     * 一个看起来完全正常的空表，运营会以为「没人需要预览」而不是「这一页坏了」。
     */
    private List<AdminUserRespDTO> listPreviewUsers() {
        List<AdminUserRespDTO> users;
        try {
            users = adminUserApi.getUserListByStatus(0).getCheckedData();
        } catch (Exception ex) {
            log.error("[listPreviewUsers][取用户列表失败，效果预览无法继续]", ex);
            throw exception(ATTENDANCE_RULE_PREVIEW_UNAVAILABLE, ex.getMessage());
        }
        return nullSafeList(users);
    }

    private static <T> List<T> nullSafeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeGrade(String grade) {
        return grade == null || grade.isBlank() ? ForayAttendanceRuleDO.GRADE_DEFAULT : grade.trim();
    }

    private static String normalizeAppliesTo(String appliesTo) {
        return appliesTo == null || appliesTo.isBlank() ? ForayAttendanceRuleDO.APPLIES_TO_ALL : appliesTo.trim();
    }

    private static int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }


    /** 规则变更后通知变更重算（事务提交后执行、有界分批；不影响规则本身已成功的事务）。 */
    private void recalcAfterRuleChange() {
        if (changeRecalcService != null) {
            changeRecalcService.recalcForRuleChange();
        }
    }

}