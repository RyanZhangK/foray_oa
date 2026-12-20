package cn.iocoder.yudao.module.system.controller.admin.member;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.system.controller.admin.member.vo.*;
import cn.iocoder.yudao.module.system.service.org.OrgMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 组织成员管理（OA-15）。
 *
 * <p>全部接口都需要组织管理权限。角色授权不在这里办理，仍由用户/角色接口按授权校验。</p>
 */
@Tag(name = "管理后台 - 组织成员")
@RestController
@RequestMapping("/system/member")
@Validated
public class OrgMemberController {

    @Resource
    private OrgMemberService orgMemberService;

    @GetMapping("/page")
    @Operation(summary = "在职成员分页", description = "登录即可，按当前登录人的部门数据范围过滤")
    public CommonResult<PageResult<OrgMemberRespVO>> getMemberPage(@Valid OrgMemberPageReqVO pageVO) {
        return success(orgMemberService.getMemberPage(pageVO));
    }

    @PostMapping("/join")
    @Operation(summary = "成员入队", description = "绑定已有账号或创建新账号；不授予角色")
    @PreAuthorize("@ss.hasPermission('system:member:manage')")
    public CommonResult<Long> join(@Valid @RequestBody OrgMemberJoinReqVO reqVO) {
        return success(orgMemberService.join(reqVO));
    }

    @PostMapping("/transfer")
    @Operation(summary = "成员转组", description = "即时更新部门范围；角色不变，需另行授权")
    @PreAuthorize("@ss.hasPermission('system:member:manage')")
    public CommonResult<Boolean> transfer(@Valid @RequestBody OrgMemberTransferReqVO reqVO) {
        return success(orgMemberService.transfer(reqVO));
    }

    @PostMapping("/leave")
    @Operation(summary = "成员离队", description = "停用账号、保留历史并撤销旧会话；在途任务不自动改派")
    @PreAuthorize("@ss.hasPermission('system:member:manage')")
    public CommonResult<Boolean> leave(@Valid @RequestBody OrgMemberLeaveReqVO reqVO) {
        return success(orgMemberService.leave(reqVO));
    }

    @PostMapping("/handover")
    @Operation(summary = "在途任务明确交接", description = "只改派处理人并留审计，不代批、不改流程状态")
    @PreAuthorize("@ss.hasPermission('system:member:manage')")
    public CommonResult<Boolean> handover(@Valid @RequestBody OrgMemberHandoverReqVO reqVO) {
        return success(orgMemberService.handover(reqVO));
    }

    @GetMapping("/audit-page")
    @Operation(summary = "组织成员变更审计分页")
    @PreAuthorize("@ss.hasPermission('system:member:manage')")
    public CommonResult<PageResult<OrgMemberAuditRespVO>> getAuditPage(
            @RequestParam(value = "userId", required = false) @Parameter(description = "成员编号") Long userId,
            @RequestParam(value = "action", required = false) @Parameter(description = "动作") String action,
            @Valid PageParam pageParam) {
        return success(orgMemberService.getAuditPage(userId, action, pageParam.getPageNo(), pageParam.getPageSize()));
    }

}
