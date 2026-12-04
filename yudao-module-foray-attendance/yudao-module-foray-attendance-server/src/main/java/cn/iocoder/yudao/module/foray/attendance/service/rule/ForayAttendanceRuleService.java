package cn.iocoder.yudao.module.foray.attendance.service.rule;

import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;

import java.time.LocalDate;
import java.util.List;

/**
 * 考勤规则 Service 接口。
 *
 * <p>周要求阈值的<b>唯一</b>读取入口。纯函数 {@code ForayAttendanceCalculator} 不自己决定阈值，
 * 一律由这里取、由调用方传入——「规则可配置」这件事只有一处实现。
 *
 * <p>阈值分级的取值链路（{@code docs/dev/threshold-grades-spec.md} §5）：
 * <ol>
 *   <li>本租户 {@code status = 0} 且适用该用户 / 其部门子树（含祖先）的规则 →
 *       取 {@code priority} 最大的一批 → 再取其中分钟数最大者（宽松优先）→ {@code matchedBy} 如实回报；</li>
 *   <li>候选集为空 → {@code tenant_id = 0} 的全局 {@code ALL} 档（同样 priority 大者 → 分钟内大者）；</li>
 *   <li>再为空 → 常量 {@link #DEFAULT_REQUIRED_MINUTES} = 1800，{@code ruleId = 0}，打 warn。</li>
 * </ol>
 *
 * <p>方法的实现来源按契约拆分（{@code docs/dev/threshold-grades-api-contract.md} §5）：
 * 「取值链路 + 默认档」由本分支（be-core）实现；「档位 CRUD + 效果预览」由 <b>be-api</b> 实现，
 * 但 Controller 已按这些签名调用，所以签名在这里先冻结。未实现时 {@link ForayAttendanceRuleServiceImpl}
 * 抛 {@link UnsupportedOperationException} 而不是返回空值——编译通过但调用到空实现，比编译失败更难查。
 */
public interface ForayAttendanceRuleService {

    /**
     * 兜底周要求（分钟），与 {@code ForayAttendanceCalculator.DEFAULT_REQUIRED_MINUTES} 同源。
     */
    int DEFAULT_REQUIRED_MINUTES = cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator
            .DEFAULT_REQUIRED_MINUTES;

    // ==================== 取值链路（be-core） ====================

    /**
     * 解析某个用户的档位（{@code docs/dev/threshold-grades-spec.md} §5）。
     *
     * <p><b>返回值一定非空</b>：四级链路走到底也会给出 1800 / ruleId=0 的兜底结论并打 warn，
     * 调用方不需要判空，也不允许用「规则缺失」解释一次算错。
     *
     * <p>这里给的是<b>档位原值</b>，不含请假折算——折算需要请假列表，由周结算层完成。
     *
     * @param userId 用户编号
     * @param deptId 用户所属部门编号，用于 {@code applies_to = 'DEPTS'} 的子树匹配（含祖先部门）；
     *               {@code null} 表示取不到部门，此时只按 {@code ALL} / {@code USERS} 匹配
     * @return 解析结果，永不为 {@code null}
     */
    ForayAttendanceRuleResolution resolveForUser(Long userId, Long deptId);

    /**
     * 解析某个用户的档位，并自己补齐部门（{@code AdminUserApi#getUser} → {@code deptId}）。
     *
     * <p>生产调用点用这个重载：调用方通常只有 userId，不该为「拿部门」再走一遍 RPC。
     * 取部门失败只是失去 {@code DEPTS} 命中机会，不改变 {@code ALL} / {@code USERS} 的结论。
     */
    ForayAttendanceRuleResolution resolveForUser(Long userId);

    /**
     * 取某用户的周要求（分钟），档位原值。语义同 {@link #resolveForUser(Long, Long)}。
     */
    int getRequiredMinutesPerWeek(Long userId, Long deptId);

    /**
     * 取某用户的周要求（分钟），档位原值；部门由本方法自己补齐。
     */
    int getRequiredMinutesPerWeek(Long userId);

    /**
     * 取当前生效的规则（默认档）：本租户规则 → 全局默认规则（tenant_id=0）→ 内置兜底。
     *
     * <p>「默认档」= 不带用户上下文的读取，只用于管理端展示「当前生效规则」一类的场景。
     * <b>结算不要用它</b>——结算必须拿到人，否则档位形同虚设。
     *
     * <p>返回值一定非空；走到兜底时会把「用什么值、为什么」打进 warn 日志。
     */
    ForayAttendanceRuleDO getEffectiveRule();

    /**
     * 取当前生效的周要求（分钟），默认档口径。语义同 {@link #getEffectiveRule()}。
     */
    int getRequiredMinutesPerWeek();

    // ==================== 档位 CRUD + 效果预览（签名冻结，实现归 be-api） ====================

    /**
     * 新建档位。
     *
     * <p>「{@code applies_to='ALL'} 时 {@code targets} 必须为空」「{@code grade} 不可重复」两条约束
     * <b>写在实现里</b>而不是只靠 {@code @Validated}：{@code @Validated} 只拦 REST 入口，
     * 而档位还会从 Job、迁移脚本、内部调用进来，漏一条就是一个「档位静默失效」的事故。
     *
     * @return 新档位编号
     */
    Long createRule(ForayAttendanceRuleSaveReqVO reqVO);

    /**
     * 修改档位（{@code PUT} 语义：全量覆盖，{@code targets} 传空数组即清空挂靠）。
     */
    void updateRule(ForayAttendanceRuleSaveReqVO reqVO);

    /**
     * 删除档位，禁止删除默认档（{@code grade = 'default' && appliesTo = 'ALL'}）。
     */
    void deleteRule(Long id);

    /**
     * 全部档位（含挂靠列表）。
     */
    List<ForayAttendanceRuleDO> getRuleList();

    /**
     * 效果预览：逐人给出命中档位、折算后阈值、本周出勤与达标结论，以及相对当前生效配置的翻转人数。
     *
     * @param weekStart 周内任意一天，{@code null} 取本周；非周一会被归一到当周周一
     */
    ForayAttendanceRuleEffectPreviewRespVO getEffectPreview(LocalDate weekStart);

    /**
     * 按编号取档位，取不到返回 {@code null}。
     *
     * <p>用于<b>解释历史</b>：快照里只存了 {@code rule_id} 与折算前后的阈值，没存档位键；
     * 周视图要显示「当时命中 manager 档」就得反查这一行。规则后来被删掉是正常的
     * （软删），这里按主键直取、不过滤 {@code deleted}，因为「这条规则曾经存在过」本身就是要显示的信息。
     *
     * <p>刻意<b>不</b>抛 {@code RULE_NOT_EXISTS}：读路径拿不到规则是常态，
     * 需要「必须存在」语义的地方（update / delete）在调用处各自判空。
     */
    ForayAttendanceRuleDO getRule(Long id);

}