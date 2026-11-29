package cn.foray.oa.server.controller.admin.core;

import cn.foray.oa.server.controller.admin.core.vo.ForayTaskAcceptReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskDueRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskSaveReqVO;
import cn.foray.oa.server.service.task.ForayTaskService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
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
 * 管理后台 - Foray 事项。
 */
@Tag(name = "管理后台 - Foray 事项")
@RestController
@RequestMapping("/foray/task")
@Validated
public class ForayTaskController {

    @Resource
    private ForayTaskService taskService;

    @PostMapping("/create")
    @Operation(summary = "创建事项")
    @PreAuthorize("@ss.hasPermission('foray:task:create')")
    public CommonResult<Long> createTask(@Valid @RequestBody ForayTaskSaveReqVO reqVO) {
        return success(taskService.createTask(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PutMapping("/update")
    @Operation(summary = "更新事项")
    @PreAuthorize("@ss.hasPermission('foray:task:update')")
    public CommonResult<Boolean> updateTask(@Valid @RequestBody ForayTaskSaveReqVO reqVO) {
        taskService.updateTask(reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除事项")
    @Parameter(name = "id", description = "事项编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:task:delete')")
    public CommonResult<Boolean> deleteTask(@RequestParam("id") Long id) {
        taskService.deleteTask(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得事项详情")
    @Parameter(name = "id", description = "事项编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:task:query')")
    public CommonResult<ForayTaskRespVO> getTask(@RequestParam("id") Long id) {
        return success(taskService.getTask(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得事项分页")
    @PreAuthorize("@ss.hasPermission('foray:task:query')")
    public CommonResult<PageResult<ForayTaskRespVO>> getTaskPage(@Valid ForayTaskPageReqVO reqVO) {
        return success(taskService.getTaskPage(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PostMapping("/accept")
    @Operation(summary = "验收事项：1 通过 / 2 退回 / 3 取消")
    @Parameter(name = "id", description = "事项编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:task:accept')")
    public CommonResult<Boolean> acceptTask(@RequestParam("id") Long id,
                                           @Valid @RequestBody ForayTaskAcceptReqVO reqVO) {
        taskService.acceptTask(id, reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/due")
    @Operation(summary = "获得事项的截止判定（逾期 / 72h 临期）")
    @Parameter(name = "id", description = "事项编号", required = true)
    @PreAuthorize("@ss.hasPermission('foray:task:query')")
    public CommonResult<ForayTaskDueRespVO> getTaskDue(@RequestParam("id") Long id) {
        return success(BeanUtils.toBean(taskService.getTaskDue(id), ForayTaskDueRespVO.class));
    }

}
