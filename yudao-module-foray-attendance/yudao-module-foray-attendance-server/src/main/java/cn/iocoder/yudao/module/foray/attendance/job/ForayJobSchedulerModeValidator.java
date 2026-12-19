package cn.iocoder.yudao.module.foray.attendance.job;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 调度源互斥校验（OA-14 / D6）：{@code xxl.job.enabled} 与 {@code foray.scheduler.in-process.enabled}
 * 不得同时为 true，否则同一批 Job 会被调度中心与进程内调度各触发一次。
 *
 * <p>启动时校验，不满足立即启动失败并给出属性名与处理建议；覆盖所有 profile 与容器环境变量
 * （只要两个属性同时为 true，无论来自哪个配置文件都会命中）。
 */
@Slf4j
@Component
public class ForayJobSchedulerModeValidator implements InitializingBean {

    @Value("${xxl.job.enabled:false}")
    private boolean xxlJobEnabled;

    @Value("${foray.scheduler.in-process.enabled:true}")
    private boolean inProcessSchedulerEnabled;

    @Override
    public void afterPropertiesSet() {
        validate(xxlJobEnabled, inProcessSchedulerEnabled);
        if (xxlJobEnabled) {
            log.info("[ForayJobSchedulerModeValidator][调度源：XXL-Job（xxl.job.enabled=true，进程内调度关闭）]");
        } else if (inProcessSchedulerEnabled) {
            log.info("[ForayJobSchedulerModeValidator][调度源：进程内调度（xxl.job.enabled=false，foray.scheduler.in-process.enabled=true）]");
        } else {
            log.warn("[ForayJobSchedulerModeValidator][两种调度源均关闭：提醒/结算/补偿不会自动触发，仅手动接口可用]");
        }
    }

    /**
     * 校验调度源互斥。两项同时开启时抛 {@link IllegalStateException}，启动失败。
     */
    public static void validate(boolean xxlJobEnabled, boolean inProcessSchedulerEnabled) {
        if (xxlJobEnabled && inProcessSchedulerEnabled) {
            throw new IllegalStateException("调度源配置冲突：xxl.job.enabled=true 与 foray.scheduler.in-process.enabled=true "
                    + "不能同时开启（同一个 Job 会被触发两次）。请二选一：使用 XXL-Job 调度中心时设置 "
                    + "foray.scheduler.in-process.enabled=false；使用进程内调度时设置 xxl.job.enabled=false。");
        }
    }

}
