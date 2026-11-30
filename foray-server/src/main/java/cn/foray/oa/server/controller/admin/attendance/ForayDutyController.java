package cn.foray.oa.server.controller.admin.attendance;

import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutyRespVO;
import cn.foray.oa.server.controller.admin.attendance.vo.ForayDutySaveReqVO;
import cn.foray.oa.server.service.attendance.ForayAttendanceService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 值日表。
 *
 * <p>两种登记方式（按日期 / 按星期）在这一个控制器里以同一种形态对外：
 * 调用方只给日期区间，拿回「哪天谁值日」，不需要知道底层混了几种登记。
 * 这与旧门户的行为一致——按日期的行优先，没有日期行才退到星期规则。
 *
 * <p>写权限码 {@code foray:duty:write} 只发给站长与维护员（见 seed），
 * 因为值日表是全队公共配置；读权限 {@code foray:duty:query} 全队可读。
 */
@Tag(name = "管理后台 - Foray 值日表")
@RestController
@RequestMapping("/foray/duty")
@Validated
public class ForayDutyController {

    @Resource
    private ForayAttendanceService attendanceService;

    @PostMapping("/save")
    @Operation(summary = "新增或修改值日登记",
            description = "dutyDate 与 weekday 二选一；都填或都不填返回 1100006005")
    @PreAuthorize("@ss.hasPermission('foray:duty:write')")
    public CommonResult<Long> saveDuty(@Valid @RequestBody ForayDutySaveReqVO reqVO) {
        return success(attendanceService.saveDuty(SecurityFrameworkUtils.getLoginUserId(), reqVO));
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除值日登记")
    @Parameter(name = "id", description = "登记编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:duty:write')")
    public CommonResult<Boolean> deleteDuty(@RequestParam("id") Long id) {
        attendanceService.deleteDuty(SecurityFrameworkUtils.getLoginUserId(), id);
        return success(true);
    }

    @GetMapping("/list")
    @Operation(summary = "列出全部值日登记（含两种方式）")
    @PreAuthorize("@ss.hasPermission('foray:duty:query')")
    public CommonResult<List<ForayDutyRespVO>> listDuty() {
        return success(attendanceService.listDuty());
    }

    @GetMapping("/roster")
    @Operation(summary = "按日期区间取出逐日值日人员", description = "按日期登记优先，其次按星期规则")
    @Parameter(name = "beginDate", description = "起始日期（含）", required = true, example = "2026-11-30")
    @Parameter(name = "endDate", description = "结束日期（不含）", required = true, example = "2026-12-07")
    @PreAuthorize("@ss.hasPermission('foray:duty:query')")
    public CommonResult<Map<LocalDate, List<Long>>> listRoster(
            @RequestParam("beginDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam("endDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return success(attendanceService.listDutyRoster(beginDate, endDate));
    }

}