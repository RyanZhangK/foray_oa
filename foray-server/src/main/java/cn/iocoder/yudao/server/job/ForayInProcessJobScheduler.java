package cn.iocoder.yudao.server.job;

import cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceSettleJob;
import cn.iocoder.yudao.module.foray.schedule.job.ForayScheduleReminderJob;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;

/**
 * 进程内定时调度器：在没有 XXL-Job 调度中心时，把对时间敏感的 Job 跑起来。
 *
 * <p>为什么需要它：{@code @XxlJob} 注解只是「注册」Handler，真正的触发来自 xxl-job-admin。
 * 本工程测试环境没有部署调度中心，{@code xxl.job.enabled=false}，
 * 结果是 {@code forayScheduleReminderJob} 与 {@code forayAttendanceSettleJob} 的代码完整却永不触发——
 * 日程提醒发不出去、周结算不生成，而且<b>不报错</b>，属于最容易漏看的「静默失效」。
 *
 * <p>为什么能直接调：两个 Job 的 Handler 方法都只依赖 Spring Bean 与 {@code TenantContextHolder}，
 * 不读 {@code XxlJobContext}（{@code @TenantJob} 切面在无上下文时会走「遍历租户」分支，
 * 单组织下等价于一次普通执行）。所以进程内直接调用与调度中心触发走的是同一条业务路径。
 *
 * <p>与调度中心并存：{@code foray.scheduler.in-process.enabled} 为 true 时本调度器生效；
 * 接入 xxl-job-admin 后应把它关掉，否则同一个 Job 会被触发两次。
 * 两个 Job 自身都是幂等的（提醒按 {@code claim} 抢占、周结算按指纹判重），
 * 所以即使短暂重叠也不会造成重复投放或重复版本，但这不能当成常态。
 */
@Slf4j
@Component
@EnableConfigurationProperties(ForayInProcessJobScheduler.SchedulerProperties.class)
public class ForayInProcessJobScheduler {

    @Resource
    private SchedulerProperties properties;

    /**
     * 日程提醒 Job。默认每分钟一次：提醒精度是分钟级，跑得太稀会让「提前 5 分钟」的提醒迟到。
     */
    @Resource
    private ForayScheduleReminderJob reminderJob;

    /**
     * 考勤周结算 Job。默认每分钟一次，自身按周幂等（指纹未变不涨版本），
     * 这样跨周之后即使漏了一次也能在下一次自愈，不必等满一周。
     */
    @Resource
    private ForayAttendanceSettleJob settleJob;

    @PostConstruct
    public void logStartup() {
        if (!properties.isEnabled()) {
            log.info("[ForayInProcessJobScheduler][未启用：foray.scheduler.in-process.enabled=false]");
            return;
        }
        log.info("[ForayInProcessJobScheduler][已启用，提醒 cron={}，周结算 cron={}]",
                properties.getReminderCron(), properties.getSettleCron());
    }

    @Scheduled(cron = "${foray.scheduler.in-process.reminder-cron:0 * * * * ?}")
    public void runReminder() {
        if (!properties.isEnabled()) {
            return;
        }
        // 心跳日志：本次进入方法这件事本身要可见。
        // 只靠「没有异常」判断健康是不成立的——方法根本没被调度、或异常被框架吞掉，
        // 两种情况下日志都会一片安静，看上去像「一切正常」。
        log.debug("[runReminder][进入]");
        try {
            String result = reminderJob.execute();
            if (result != null && !result.contains("没有到点")) {
                log.info("[runReminder][{}]", result);
            }
        } catch (Throwable ex) {
            // 捕 Throwable 而不只是 Exception：Error 同样会让这一分钟的提醒永久丢失
            log.error("[runReminder][执行异常]", ex);
        }
    }

    @Scheduled(cron = "${foray.scheduler.in-process.settle-cron:0 * * * * ?}")
    public void runSettle() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            settleJob.settle(null);
        } catch (Throwable ex) {
            log.error("[runSettle][执行异常]", ex);
        }
    }

    /**
     * 调度配置。
     */
    @Data
    @ConfigurationProperties(prefix = "foray.scheduler.in-process")
    public static class SchedulerProperties {

        /**
         * 是否启用进程内调度。接入 XXL-Job 调度中心后必须设为 false，否则 Job 会跑两遍。
         */
        private boolean enabled = true;

        /**
         * 提醒 Job 的 cron。
         */
        private String reminderCron = "0 * * * * ?";

        /**
         * 周结算 Job 的 cron。
         */
        private String settleCron = "0 * * * * ?";

    }

}