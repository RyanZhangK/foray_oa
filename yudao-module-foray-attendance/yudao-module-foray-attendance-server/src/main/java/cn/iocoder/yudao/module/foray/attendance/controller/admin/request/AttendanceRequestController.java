package cn.iocoder.yudao.module.foray.attendance.controller.admin.request;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.service.request.AttendanceRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 假勤申请（请假 / 补卡）。路径统一 {@code /foray/attendance/request}。
 *
 * <p>权限沿用考勤打卡的查询点 {@code foray:attendance:punch:query}（不新增菜单 / 权限种子，与 OA-11a 契约一致）；
 * 用户编号只取登录态，不接受入参；审批走真实 BPM 任务接口（{@code PUT /bpm/task/approve|reject}），本控制器不提供审批入口。
 */
@Tag(name = "管理后台 - 假勤申请")
@RestController
@RequestMapping("/foray/attendance/request")
@Validated
public class AttendanceRequestController {

    @Resource
    private AttendanceRequestService requestService;

    @PostMapping("/submit")
    @Operation(summary = "提交假勤申请", description = "请假 / 补卡；审批通过才生效。同一 requestKey 重放只返回同一申请编号")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:query')")
    public CommonResult<Long> submit(@Valid @RequestBody AttendanceSubmitVO reqVO) {
        return success(requestService.submit(reqVO));
    }

    @GetMapping("/my-page")
    @Operation(summary = "获得我的假勤申请分页")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:query')")
    public CommonResult<PageResult<AttendanceRequestRespVO>> getMyPage(@Valid AttendanceRequestPageReqVO reqVO) {
        return success(requestService.getMyPage(reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "获得我的假勤申请详情", description = "仅本人可读；含实时处理人与申请历史")
    @Parameter(name = "id", description = "申请编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:query')")
    public CommonResult<AttendanceRequestRespVO> get(@RequestParam("id") Long id) {
        return success(requestService.get(id));
    }

    @PostMapping("/withdraw")
    @Operation(summary = "撤回假勤申请", description = "仅审批中的本人申请可撤回；先取消 BPM 流程，再迁移为 WITHDRAWN")
    @PreAuthorize("@ss.hasPermission('foray:attendance:punch:query')")
    public CommonResult<Boolean> withdraw(@Valid @RequestBody AttendanceWithdrawVO reqVO) {
        requestService.withdraw(reqVO.getId());
        return success(true);
    }

}
