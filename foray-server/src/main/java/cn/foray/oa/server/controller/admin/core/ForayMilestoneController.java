package cn.foray.oa.server.controller.admin.core;

import cn.foray.oa.server.controller.admin.core.vo.ForayMilestonePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneSaveReqVO;
import cn.foray.oa.server.service.milestone.ForayMilestoneService;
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
 * 管理后台 - Foray 里程碑。
 */
@Tag(name = "管理后台 - Foray 里程碑")
@RestController
@RequestMapping("/foray/milestone")
@Validated
public class ForayMilestoneController {

    @Resource
    private ForayMilestoneService milestoneService;

    @PostMapping("/create")
    @Operation(summary = "创建里程碑")
    @PreAuthorize("@ss.hasPermission('foray:milestone:create')")
    public CommonResult<Long> createMilestone(@Valid @RequestBody ForayMilestoneSaveReqVO reqVO) {
        return success(milestoneService.createMilestone(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PutMapping("/update")
    @Operation(summary = "更新里程碑")
    @PreAuthorize("@ss.hasPermission('foray:milestone:update')")
    public CommonResult<Boolean> updateMilestone(@Valid @RequestBody ForayMilestoneSaveReqVO reqVO) {
        milestoneService.updateMilestone(reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除里程碑")
    @Parameter(name = "id", description = "里程碑编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:milestone:delete')")
    public CommonResult<Boolean> deleteMilestone(@RequestParam("id") Long id) {
        milestoneService.deleteMilestone(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得里程碑详情")
    @Parameter(name = "id", description = "里程碑编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:milestone:query')")
    public CommonResult<ForayMilestoneRespVO> getMilestone(@RequestParam("id") Long id) {
        return success(milestoneService.getMilestone(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得里程碑分页")
    @PreAuthorize("@ss.hasPermission('foray:milestone:query')")
    public CommonResult<PageResult<ForayMilestoneRespVO>> getMilestonePage(@Valid ForayMilestonePageReqVO reqVO) {
        return success(milestoneService.getMilestonePage(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

}
