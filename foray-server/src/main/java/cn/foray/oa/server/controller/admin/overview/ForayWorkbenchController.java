package cn.foray.oa.server.controller.admin.overview;

import cn.foray.oa.server.controller.admin.overview.vo.ForayWorkbenchRespVO;
import cn.foray.oa.server.service.overview.ForayWorkbenchService;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;


/**
 * Foray 工作台接口。
 *
 * <p>权限码给到最宽的一档 {@code foray:task:query}：工作台是「我自己的待办」，
 * 没有事项查询权限的人在这个系统里本就无事可做；真正的隔离靠数据范围
 * （可见部门集合）而不是权限码。
 */
@Tag(name = "管理后台 - Foray 工作台")
@RestController
@RequestMapping("/foray/workbench")
public class ForayWorkbenchController {

    @Resource
    private ForayWorkbenchService workbenchService;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @GetMapping("/summary")
    @Operation(summary = "获得工作台（我的待办 / 待批复采购 / 本周考勤 / 群体风险）")
    @PreAuthorize("@ss.hasPermission('foray:task:query')")
    public CommonResult<ForayWorkbenchRespVO> getWorkbench() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        var scope = dataScopeHelper.resolve(userId);
        List<Long> visible = scope.isAllGroups()
                ? null
                : new ArrayList<>(dataScopeHelper.viewableDeptIds(scope));
        return success(workbenchService.getWorkbench(userId, visible));
    }

}