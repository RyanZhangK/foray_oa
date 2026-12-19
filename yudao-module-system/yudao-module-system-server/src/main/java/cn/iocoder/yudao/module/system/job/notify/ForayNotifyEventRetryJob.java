package cn.iocoder.yudao.module.system.job.notify;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.job.TenantJob;
import cn.iocoder.yudao.module.system.service.notify.ForayNotifyEventService;
import com.xxl.job.core.handler.annotation.XxlJob;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * OA-18 站内信事件箱重试 Job
 *
 * <p>每轮做三件事：回收僵死的 PROCESSING（5 分钟未完成）、投递到期的 PENDING/FAILED 事件（失败退避 1/5/15/60 分钟）、
 * 超过 5 次进入 DEAD 等人工重放。与进程内调度器共用同一 Handler，两个调度源互斥由
 * {@code ForayJobSchedulerModeValidator} 保证。
 */
@Component
@Slf4j
public class ForayNotifyEventRetryJob {

    private static final int BATCH_SIZE = 200;

    @Resource
    private ForayNotifyEventService forayNotifyEventService;

    @XxlJob("forayNotifyEventRetryJob")
    @TenantJob
    public String execute() {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        int delivered = forayNotifyEventService.dispatchDueEvents(tenantId, BATCH_SIZE);
        if (delivered > 0) {
            log.info("[execute][租户({}) 重试投递站内信事件 {} 条]", tenantId, delivered);
        }
        return "重试投递站内信事件 " + delivered + " 条";
    }

}
