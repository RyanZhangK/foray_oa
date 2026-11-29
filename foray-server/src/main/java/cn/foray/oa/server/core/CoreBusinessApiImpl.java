package cn.foray.oa.server.core;

import cn.foray.oa.module.core.business.api.CoreBusinessApi;
import cn.foray.oa.module.core.business.dto.ForayProjectProgressRespDTO;
import cn.foray.oa.module.core.business.dto.ForayTaskDueRespDTO;
import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;
import cn.foray.oa.server.service.task.ForayTaskService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * {@link CoreBusinessApi} 的单体实现。
 *
 * <p>为什么不做 Feign：plan.md 3.1 硬约束是「模块化单体、不引注册与配置中心」，
 * 所以跨模块调用就是同进程的 Java 调用。接口放在 {@code foray-module-core} 的
 * {@code business/api} 包里，是为了让将来的其它模块（考勤、采购）也能依赖契约而不依赖实现——
 * 真到要拆服务那天，只需把这个实现换成 {@code @FeignClient}，调用方一行都不用改。
 */
@Service
public class CoreBusinessApiImpl implements CoreBusinessApi {

    @Resource
    private ForayTaskService taskService;

    @Override
    public ForayProjectProgressRespDTO getProjectProgress(Long projectId) {
        return taskService.getProjectProgress(projectId);
    }

    @Override
    public ForayTaskDueRespDTO getTaskDue(Long taskId) {
        return taskService.getTaskDue(taskId);
    }

    @Override
    public ForayWorkbenchSummaryRespDTO getWorkbenchSummary(Long userId) {
        return taskService.getWorkbenchSummary(userId);
    }

}