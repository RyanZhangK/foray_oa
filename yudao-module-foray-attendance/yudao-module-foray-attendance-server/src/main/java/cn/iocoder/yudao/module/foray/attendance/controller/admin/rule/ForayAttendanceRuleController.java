package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleEffectPreviewRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleSaveReqVO;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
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
import java.util.List;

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
@Tag(name = "管理后台 - 考勤规则")
@RestController
@RequestMapping("/foray/attendance/rule")
@Validated
public class ForayAttendanceRuleController {

    @Resource
    private ForayAttendanceRuleService ruleService;

    @GetMapping("/list")
    @Operation(summary = "获得全部考勤规则（档位）", description = "含挂靠列表；appliesTo='ALL' 时 targets 为空数组而不是 null")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:query')")
    public CommonResult<List<ForayAttendanceRuleRespVO>> getRuleList() {
        return success(ruleService.getRuleList().stream()
                .map(ForayAttendanceConvert::convert)
                .toList());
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