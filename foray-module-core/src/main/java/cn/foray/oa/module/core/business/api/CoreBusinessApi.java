package cn.foray.oa.module.core.business.api;

import cn.foray.oa.module.core.business.dto.ForayProjectProgressRespDTO;
import cn.foray.oa.module.core.business.dto.ForayTaskDueRespDTO;
import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;

/**
 * 核心业务对外能力（事项 / 项目 / 日程的口径出口）。
 *
 * <p>为什么要在 core 里定义这个接口、而不是让其它模块直接调 foray-server 的 Service：
 * plan.md 3.3 把事项 / 项目 / 日程划给 {@code foray-module-core}，考勤与采购是另外两个模块。
 * 考勤要读「未完成事项」做数据质量判定、采购要按项目归集金额，两者都需要事项数据，
 * 但都**不允许依赖 foray-server**（模块化单体硬约束）。所以口径从 core 的 api 包出去，
 * 具体落库实现在 foray-server，组装成一个本地 bean。
 *
 * <p>这里刻意不用 yudao 的 {@code CommonResult} 包装、也不加 {@code @FeignClient}：
 * 单体里是同进程调用，包一层 Result 只会让调用方多写一次 {@code checkError}，
 * 真的失败就该抛业务异常（{@code ServiceException}）让全局处理器兜住。
 *
 * <p>与 yudao 的 api 包区别：yudao 的 api 是跨服务 RPC 契约，这里的 api 是跨模块本地契约，
 * 因此只放「纯计算 + 读」的能力，写入仍然走各自模块的 Service。
 */
public interface CoreBusinessApi {

    /**
     * 计算某个项目的完成度。
     *
     * @param projectId 项目编号
     * @return 完成度摘要；项目下没有有效事项时 {@code percent} 为 null
     */
    ForayProjectProgressRespDTO getProjectProgress(Long projectId);

    /**
     * 计算某个事项的截止与临期状态。
     *
     * @param taskId 事项编号
     * @return 截止摘要；事项不存在时抛业务异常
     */
    ForayTaskDueRespDTO getTaskDue(Long taskId);

    /**
     * 汇总某个用户的工作台待办。
     *
     * @param userId 用户编号
     * @return 待办摘要；没有待办时各项计数为 0、{@code nextDueBoundary} 为 null
     */
    ForayWorkbenchSummaryRespDTO getWorkbenchSummary(Long userId);

}