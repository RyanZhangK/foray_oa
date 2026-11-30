package cn.foray.oa.server.controller.admin.overview;

import cn.foray.oa.server.controller.admin.overview.vo.ForayOverviewRespVO;
import cn.foray.oa.server.service.overview.ForayOverviewService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;


/**
 * Foray 总览接口。
 *
 * <p>权限码沿用事项的查询权限 {@code foray:task:query}：总览是「把事项/项目/采购/考勤数一遍」，
 * 没有它的人本来就不该打开工作区首页；总览不再单造一个查询权限码，
 * 那只会让角色配置多一步而没有任何安全收益（可见范围已经由数据权限压住）。
 */
@Tag(name = "管理后台 - Foray 总览")
@RestController
@RequestMapping("/foray/overview")
public class ForayOverviewController {

    @Resource
    private ForayOverviewService overviewService;

    @Resource
    private cn.foray.oa.server.service.support.ForayDataScopeHelper dataScopeHelper;

    @GetMapping("/summary")
    @Operation(summary = "获得总览（项目 / 事项 / 采购 / 考勤四块）")
    @PreAuthorize("@ss.hasPermission('foray:task:query')")
    public CommonResult<ForayOverviewRespVO> getOverview() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        var scope = dataScopeHelper.resolve(userId);
        // viewableDeptIds 在全量可见时返回全部组部门（不是 null），
        // 这里把这两种情况区分开：组员传集合，全量可见传 null（表示「不加组条件」）。
        java.util.List<Long> visible = scope.isAllGroups()
                ? null
                : new java.util.ArrayList<>(dataScopeHelper.viewableDeptIds(scope));
        return success(overviewService.getOverview(visible));
    }

}