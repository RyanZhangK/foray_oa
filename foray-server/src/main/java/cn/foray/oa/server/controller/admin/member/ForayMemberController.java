package cn.foray.oa.server.controller.admin.member;

import cn.foray.oa.server.controller.admin.member.vo.ForayMemberRespVO;
import cn.foray.oa.server.service.member.ForayMemberService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 成员目录。
 *
 * <p>权限码 {@code foray:member:query}：已落库（system_menu 25431，2026-11-30 那次
 * 「成员侧五页 + admin/member/preference 权限码」提交里补的），并已授给
 * 站长 / 组长 / 维护员 / 队员四个 foray 角色；访客（{@code foray_guest}）没有这个码，
 * 因此拿不到任何组的人名单——这正是我们要的：访客不进组，也不该看到组名册。
 *
 * <p>当初设计时这个码还不在菜单表里、准备用 {@code foray:schedule:query} 之类的查询码过渡；
 * 既然它已经预置且已授权，就不再挂过渡码——一个接口挂五个权限码的 {@code hasAnyPermissions}
 * 会让「谁能调它」这个问题在代码里失去答案。
 */
@Tag(name = "管理后台 - Foray 成员目录")
@RestController
@RequestMapping("/foray/member")
@Validated
public class ForayMemberController {

    @Resource
    private ForayMemberService memberService;

    @GetMapping("/list")
    @Operation(summary = "按组查成员", description = "deptIds 省略时返回调用者可见的全部组；越界的组直接剔除，不报错。只返回启用账号")
    @Parameter(name = "deptIds", description = "组部门编号，逗号分隔（如 155,158）；省略表示全部可见组", example = "155,158")
    @PreAuthorize("@ss.hasPermission('foray:member:query')")
    public CommonResult<List<ForayMemberRespVO>> listMembers(
            @RequestParam(value = "deptIds", required = false) List<Long> deptIds) {
        return success(memberService.listMembers(SecurityFrameworkUtils.getLoginUserId(), deptIds));
    }

}