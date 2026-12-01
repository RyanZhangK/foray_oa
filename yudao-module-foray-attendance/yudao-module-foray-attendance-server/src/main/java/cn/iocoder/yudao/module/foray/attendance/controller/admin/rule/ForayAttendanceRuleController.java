package cn.iocoder.yudao.module.foray.attendance.controller.admin.rule;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.rule.vo.ForayAttendanceRuleUpdateReqVO;
import cn.iocoder.yudao.module.foray.attendance.convert.ForayAttendanceConvert;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceRuleDO;
import cn.iocoder.yudao.module.foray.attendance.service.rule.ForayAttendanceRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 考勤规则（周出勤要求）。
 *
 * <p>这里是「30 小时」这个数字<b>唯一</b>的权威来源：代码里的常量只是规则行缺失时的兜底。
 * 改规则<b>不会</b>追溯历史结论——结算快照里存的是当时的阈值。
 */
@Tag(name = "管理后台 - 考勤规则")
@RestController
@RequestMapping("/foray/attendance/rule")
@Validated
public class ForayAttendanceRuleController {

    @Resource
    private ForayAttendanceRuleService ruleService;

    @PutMapping
    @Operation(summary = "更新考勤规则", description = "仅影响之后的结算；已出的历史结论不追溯")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:update')")
    public CommonResult<Boolean> updateRule(@Valid @RequestBody ForayAttendanceRuleUpdateReqVO reqVO) {
        ruleService.updateRule(reqVO);
        return success(true);
    }

    @GetMapping
    @Operation(summary = "获得当前生效的考勤规则")
    @PreAuthorize("@ss.hasPermission('foray:attendance:rule:query')")
    public CommonResult<ForayAttendanceRuleRespVO> getEffectiveRule() {
        ForayAttendanceRuleDO rule = ruleService.getEffectiveRule();
        return success(ForayAttendanceConvert.convert(rule));
    }

}
