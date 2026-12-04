package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleTargetRespVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleTargetDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceRuleTargetMapper;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendanceRuleTargetTypeEnum;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 考勤规则（档位 + 周出勤要求）。
 *
 * <p>这里是「每周多少小时」这个数字<b>唯一</b>的权威来源：代码里的常量只是规则行缺失时的兜底。
 * 改规则<b>不会</b>追溯历史结论——结算快照里存的是当时的阈值。
 *
 * <p>接口按 {@code docs/dev/threshold-grades-api-contract.md}（冻结版）实现：
 * <ul>
 *   <li>{@code GET ``}：保留的旧接口，返回当前生效的<b>默认档</b>（前端概览页在用，不要破坏）；</li>
 *   <li>{@code GET /list}：全部档位（含挂靠列表），{@code targets} 恒为数组；</li>
 *   <li>{@code POST / PUT / DELETE}：档位 CRUD，写操作复用 {@code :update} 权限；</li>
 *   <li>{@code GET /effect-preview}：效果预览，改阈值前先看「这一改谁从不达标变达标」。</li>
 * </ul>
 *
 * <p>本类只做参数搬运与 DO→VO 转换，所有规则语义（含 {@code changedFromCurrent} 的口径）都在
 * {@link ForayAttendanceRuleService#getEffectPreview(LocalDate)} 里，避免两处各写一套判定逻辑。
 */
@Slf4j
@Tag(name = "管理后台 - 考勤规则")
@RestController
@RequestMapping("/foray/attendance/rule")
@Validated
public class ForayAttendanceRuleController {

    @Resource
    private ForayAttendanceRuleService ruleService;

    @Resource
    private ForayAttendanceRuleTargetMapper ruleTargetMapper;

    @Resource
    private AdminUserApi adminUserApi;

    @Resource
    private DeptApi deptApi;

    @GetMapping("/list")
    @Operation(summary = "获得全部考勤规则（档位）", description = "含挂靠列表；appliesTo='ALL' 时 targets 为空数组而不是 null")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:query')")
    public CommonResult<List<ForayAttendanceRuleRespVO>> getRuleList() {
        List<ForayAttendanceRuleDO> rules = ruleService.getRuleList();
        return success(ForayAttendanceConvert.convertRuleList(rules, loadTargetsByRule(rules)));
    }

    /**
     * 批量取所有规则的挂靠，并按 {@code ruleId} 分组、按类型补齐 {@code targetName}。
     *
     * <p><b>SQL 次数与规则数无关</b>，固定 3 次：挂靠行一次 {@code IN}、用户名一次批量、部门名一次批量。
     * 这里刻意不做「逐条规则查一次」——那就是 N+1，档位一多列表接口立刻变成几十次 SQL。
     *
     * <p>名字查不到（用户已删 / 部门已删）时不能静默丢字段：管理页会看到一个只有 id 的挂靠，
     * 用户根本认不出是谁。这里回填 {@code "已删除的用户(<id>)"} 这样的占位名，
     * 让「挂着一条失效挂靠」这件事在界面可见，用户自己决定要不要清掉。
     *
     * @return 规则编号 → 挂靠 VO 列表；没有挂靠的规则不在 map 里（{@code ALL} 档就是这种）
     */
    private Map<Long, List<ForayAttendanceRuleTargetRespVO>> loadTargetsByRule(List<ForayAttendanceRuleDO> rules) {
        if (rules == null || rules.isEmpty()) {
            return Map.of();
        }
        List<Long> ruleIds = rules.stream()
                .map(ForayAttendanceRuleDO::getId)
                .filter(Objects::nonNull)
                .toList();
        List<ForayAttendanceRuleTargetDO> targets = ruleTargetMapper.selectListByRuleIds(ruleIds);
        if (targets == null || targets.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ForayAttendanceRuleTargetRespVO>> targetsByRule = new LinkedHashMap<>();
        for (ForayAttendanceRuleTargetDO target : targets) {
            if (target.getRuleId() == null) {
                continue;
            }
            targetsByRule.computeIfAbsent(target.getRuleId(), key -> new ArrayList<>())
                    .add(new ForayAttendanceRuleTargetRespVO(target.getTargetType(), target.getTargetId(), null));
        }

        // 一次批量把两类名字都取回来，再统一回填；空集合不发起调用（避免 IN () 与无谓 RPC）
        Set<Long> userIds = collectTargetIds(targets, ForayAttendanceRuleTargetTypeEnum.USER);
        Set<Long> deptIds = collectTargetIds(targets, ForayAttendanceRuleTargetTypeEnum.DEPT);
        Map<Long, String> userNameMap = new HashMap<>();
        if (!isEmpty(userIds)) {
            for (AdminUserRespDTO user : nullSafeList(adminUserApi.getUserList(userIds).getCheckedData())) {
                userNameMap.put(user.getId(), user.getNickname());
            }
        }
        Map<Long, String> deptNameMap = new HashMap<>();
        if (!isEmpty(deptIds)) {
            for (DeptRespDTO dept : nullSafeList(deptApi.getDeptList(deptIds).getCheckedData())) {
                deptNameMap.put(dept.getId(), dept.getName());
            }
        }
        targetsByRule.values().forEach(list ->
                ForayAttendanceConvert.fillTargetNames(list, userNameMap, deptNameMap));
        markDanglingTargets(targetsByRule);
        return targetsByRule;
    }

    /**
     * 名字表里没有的挂靠 = 该用户 / 部门已被删除，回填占位名并打一条 warn。
     *
     * <p>不回填的话前端只能显示裸 id；直接删掉这一行更糟——用户会以为挂靠还在。
     */
    private static void markDanglingTargets(Map<Long, List<ForayAttendanceRuleTargetRespVO>> targetsByRule) {
        List<Long> missingUserIds = new ArrayList<>();
        List<Long> missingDeptIds = new ArrayList<>();
        for (List<ForayAttendanceRuleTargetRespVO> list : targetsByRule.values()) {
            for (ForayAttendanceRuleTargetRespVO target : list) {
                if (target.getTargetName() != null || target.getTargetId() == null) {
                    continue;
                }
                if (ForayAttendanceRuleTargetTypeEnum.USER.getTargetType().equals(target.getTargetType())) {
                    target.setTargetName("已删除的用户(" + target.getTargetId() + ")");
                    missingUserIds.add(target.getTargetId());
                } else if (ForayAttendanceRuleTargetTypeEnum.DEPT.getTargetType().equals(target.getTargetType())) {
                    target.setTargetName("已删除的部门(" + target.getTargetId() + ")");
                    missingDeptIds.add(target.getTargetId());
                }
            }
        }
        if (!missingUserIds.isEmpty() || !missingDeptIds.isEmpty()) {
            log.warn("[markDanglingTargets][存在已失效的挂靠，用户={} 部门={}]", missingUserIds, missingDeptIds);
        }
    }

    private static Set<Long> collectTargetIds(List<ForayAttendanceRuleTargetDO> targets,
                                              ForayAttendanceRuleTargetTypeEnum type) {
        Set<Long> ids = new LinkedHashSet<>();
        for (ForayAttendanceRuleTargetDO target : targets) {
            if (target.getTargetId() != null && type.getTargetType().equalsIgnoreCase(trimToNull(target.getTargetType()))) {
                ids.add(target.getTargetId());
            }
        }
        return ids;
    }

    private static <T> List<T> nullSafeList(List<T> list) {
        return list == null ? List.of() : list;
    }

    /**
     * 空集合直接返回空表，不发 RPC。{@code AdminUserApi#getUserList} /
     * {@code DeptApi#getDeptList} 收到空集合虽然会自己短路，但走一次 Feign 调用栈本身有开销，
     * 而「这条规则没有 USER 挂靠」是常态。
     */
    private static boolean isEmpty(Set<Long> ids) {
        return ids == null || ids.isEmpty();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @GetMapping
    @Operation(summary = "获得当前生效的考勤规则", description = "保留接口：返回当前生效的默认档；阈值分级后请优先使用 /list")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:query')")
    public CommonResult<ForayAttendanceRuleRespVO> getEffectiveRule() {
        return success(ForayAttendanceConvert.convert(ruleService.getEffectiveRule()));
    }

    @PostMapping
    @Operation(summary = "新建考勤规则（档位）", description = "appliesTo='ALL' 时 targets 必须为空；档位键不可重复")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:update')")
    public CommonResult<Long> createRule(@Valid @RequestBody ForayAttendanceRuleSaveReqVO reqVO) {
        return success(ruleService.createRule(reqVO));
    }

    @PutMapping
    @Operation(summary = "更新考勤规则（档位）", description = "全量覆盖：targets 传空数组即清空挂靠；仅影响之后的结算，不追溯历史结论")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:update')")
    public CommonResult<Boolean> updateRule(@Valid @RequestBody ForayAttendanceRuleSaveReqVO reqVO) {
        ruleService.updateRule(reqVO);
        return success(true);
    }

    @DeleteMapping
    @Operation(summary = "删除考勤规则（档位）", description = "默认档（grade='default' 且 appliesTo='ALL'）不允许删除")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:update')")
    public CommonResult<Boolean> deleteRule(@RequestParam("id") Long id) {
        ruleService.deleteRule(id);
        return success(true);
    }

    @GetMapping("/effect-preview")
    @Operation(summary = "考勤规则效果预览", description = "逐人给出命中档位、折算后阈值、本周出勤与达标结论，"
            + "以及与当前生效配置相比 metRequired 改变的人数；weekStart 缺省取本周，非周一会被归一到当周周一")
    @Parameter(name = "weekStart", description = "周内任意一天，格式 yyyy-MM-dd，不传默认本周", example = "2026-12-07")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:query')")
    public CommonResult<ForayAttendanceRuleEffectPreviewRespVO> getEffectPreview(
            @RequestParam(value = "weekStart", required = false)
            @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate weekStart) {
        return success(ruleService.getEffectPreview(weekStart));
    }

}