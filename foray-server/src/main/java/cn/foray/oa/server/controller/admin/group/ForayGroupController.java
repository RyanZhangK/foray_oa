package cn.foray.oa.server.controller.admin.group;

import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;
import cn.foray.oa.server.service.group.ForayGroupMappingServiceImpl;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 组口径与按组菜单控制器。
 *
 * <p>实际路径 {@code /admin-api/foray/**}（admin 前缀规则命中本包）。
 *
 * <p>为什么菜单可见性放在后端算：组是数据权限的一部分，前端自评会让「看不见」变成
 * 「点得到但 403」，体验和安全性都差。前端只消费这里返回的 href/no，与 nav.ts 同源。
 */
@Tag(name = "管理后台 - Foray 组口径")
@RestController
@RequestMapping("/foray")
@Validated
public class ForayGroupController {

    @Resource
    private ForayGroupMappingServiceImpl groupMappingService;

    @GetMapping("/me/groups")
    @Operation(summary = "获取当前登录用户的组与可见菜单")
    public CommonResult<ForayGroupMenuRespDTO> getMyGroups() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        return success(groupMappingService.getGroupMenus(userId));
    }

    @GetMapping("/me/depts")
    @Operation(summary = "获取当前登录用户可见组对应的部门编号")
    public CommonResult<Map<String, Long>> getMyDeptIds() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        // 前端表单需要「组名 → 部门编号」这层翻译：采购的申请组别、事项的主责组
        // 后端都只认 system_dept.id。这里只返回调用者自己可见的那几个组，不泄露全量部门表。
        return success(groupMappingService.resolveMyDeptIds(userId));
    }

    @PostMapping("/group/seed")
    @Operation(summary = "初始化五个组（部门 + 岗位 + 权限码），幂等")
    @PreAuthorize("@ss.hasPermission('foray:project:create')")
    public CommonResult<Object> seed() {
        // 该接口会写 system_dept / system_post / system_role / system_menu 与会话角色授权，
        // 属于管理动作，必须站到「能写业务数据」这一档权限之后；只建部门与岗位，不动任何人员。
        return success(groupMappingService.seed());
    }

}