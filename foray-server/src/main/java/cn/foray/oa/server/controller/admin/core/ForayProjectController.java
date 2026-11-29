package cn.foray.oa.server.controller.admin.core;

import cn.foray.oa.server.controller.admin.core.vo.ForayProjectPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectSaveReqVO;
import cn.foray.oa.server.service.project.ForayProjectService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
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

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 管理后台 - Foray 项目。
 *
 * <p>路径前缀 {@code /admin-api} 由 yudao 的 {@code WebMvcRegistrations} 按包名
 * {@code **.controller.admin.**} 自动加，这里只声明 {@code /foray/project}。
 *
 * <p>权限模型：这里只用 {@code @PreAuthorize} 做「有没有登录 + 是不是管理端」这一层，
 * 真正「能看哪些组的数据」在 Service 里按组判定——把组过滤写成 SpEL 注解会难维护也难测。
 */
@Tag(name = "管理后台 - Foray 项目")
@RestController
@RequestMapping("/foray/project")
@Validated
public class ForayProjectController {

    @Resource
    private ForayProjectService projectService;

    @PostMapping("/create")
    @Operation(summary = "创建项目")
    @PreAuthorize("@ss.hasPermission('foray:project:create')")
    public CommonResult<Long> createProject(@Valid @RequestBody ForayProjectSaveReqVO reqVO) {
        return success(projectService.createProject(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PutMapping("/update")
    @Operation(summary = "更新项目")
    @PreAuthorize("@ss.hasPermission('foray:project:update')")
    public CommonResult<Boolean> updateProject(@Valid @RequestBody ForayProjectSaveReqVO reqVO) {
        projectService.updateProject(reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除项目")
    @Parameter(name = "id", description = "项目编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:project:delete')")
    public CommonResult<Boolean> deleteProject(@RequestParam("id") Long id) {
        projectService.deleteProject(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得项目详情（含进度）")
    @Parameter(name = "id", description = "项目编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:project:query')")
    public CommonResult<ForayProjectRespVO> getProject(@RequestParam("id") Long id) {
        return success(projectService.getProject(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得项目分页")
    @PreAuthorize("@ss.hasPermission('foray:project:query')")
    public CommonResult<PageResult<ForayProjectRespVO>> getProjectPage(@Valid ForayProjectPageReqVO reqVO) {
        return success(projectService.getProjectPage(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

}
