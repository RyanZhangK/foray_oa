package cn.iocoder.yudao.server.job;

import cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceCompensationJob;
import cn.iocoder.yudao.module.foray.attendance.job.ForayAttendanceSettleJob;
import cn.iocoder.yudao.module.foray.schedule.job.ForayScheduleReminderJob;
import cn.iocoder.yudao.module.system.job.notify.ForayNotifyEventRetryJob;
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
 * 结果是 {@code forayScheduleReminderJob} 与考勤结算 Job 的代码完整却永不触发——
 * 日程提醒发不出去、周结算不生成，而且<b>不报错</b>，属于最容易漏看的「静默失效」。
 *
 * <p>为什么能直接调：两个 Job 的 Handler 方法都只依赖 Spring Bean 与 {@code TenantContextHolder}，
 * 不读 {@code XxlJobContext}（{@code @TenantJob} 切面在无上下文时会走「遍历租户」分支，
 * 单组织下等价于一次普通执行）。所以进程内直接调用与调度中心触发走的是同一条业务路径。
 *
 * <p>调度源互斥（OA-14）：{@code foray.scheduler.in-process.enabled} 与 {@code xxl.job.enabled}
 * 不得同时为 true，否则启动直接失败（见 {@code ForayJobSchedulerModeValidator}）。
 * 进程内模式包含提醒（每分钟）、NORMAL 周结算（每周一次）、COMPENSATION 漏算补偿（每日一次）；
 * CHANGE_RECALC 变更重算由数据变更事务提交后触发，不依赖固定 cron。
 * 三个考勤入口均为独立 Bean/日志标识，绝不合并成每分钟全租户重算。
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
     * NORMAL 正常周结算 Job：默认每周一 00:05 一次，仅结算上一自然周整租户。
     * 不再每分钟全量重算——历史周漏算由补偿 Job 负责，变更由变更重算入口负责。
     */
    @Resource
    private ForayAttendanceSettleJob settleJob;

    /**
     * COMPENSATION 漏算补偿 Job：默认每日 01:30 一次，只回看最近 N 周补算无结算版本的用户周。
     */
    @Resource
    private ForayAttendanceCompensationJob compensationJob;

    /**
     * OA-18 站内信事件箱重试 Job：投递失败退避重试、回收僵死 PROCESSING、到点发布公告；默认每 2 分钟一次。
     */
    @Resource
    private ForayNotifyEventRetryJob notifyEventRetryJob;

    @PostConstruct
    public void logStartup() {
        if (!properties.isEnabled()) {
            log.info("[ForayInProcessJobScheduler][未启用：foray.scheduler.in-process.enabled=false]");
            return;
        }
        log.info("[ForayInProcessJobScheduler][已启用，提醒 cron={}，NORMAL 周结算 cron={}，COMPENSATION 漏算补偿 cron={}，站内信重试 cron={}，变更重算由数据变更事务提交后触发]",
                properties.getReminderCron(), properties.getNormalSettleCron(), properties.getCompensationCron(), properties.getNotifyRetryCron());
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

    /**
     * NORMAL 正常周结算：每周一次，仅上一自然周整租户。
     */
    @Scheduled(cron = "${foray.scheduler.in-process.normal-settle-cron:0 5 0 ? * MON}")
    public void runNormalSettle() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            settleJob.execute();
        } catch (Throwable ex) {
            log.error("[runNormalSettle][执行异常]", ex);
        }
    }

    /**
     * COMPENSATION 漏算补偿：每日一次，有界回看窗口，只补无结算版本的用户周。
     */
    @Scheduled(cron = "${foray.scheduler.in-process.compensation-cron:0 30 1 * * ?}")
    public void runCompensation() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            compensationJob.execute();
        } catch (Throwable ex) {
            log.error("[runCompensation][执行异常]", ex);
        }
    }

    /**
     * OA-18 站内信事件箱重试：投递失败重试、回收僵死 PROCESSING、到点发布公告。
     */
    @Scheduled(cron = "${foray.scheduler.in-process.notify-retry-cron:30 */2 * * * ?}")
    public void runNotifyRetry() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            String result = notifyEventRetryJob.execute();
            if (result != null && !result.endsWith(" 0 条")) {
                log.info("[runNotifyRetry][{}]", result);
            }
        } catch (Throwable ex) {
            log.error("[runNotifyRetry][执行异常]", ex);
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
         * NORMAL 正常周结算 Job 的 cron：默认每周一 00:05（上一自然周整租户）。
         */
        private String normalSettleCron = "0 5 0 ? * MON";

        /**
         * COMPENSATION 漏算补偿 Job 的 cron：默认每日 01:30（最近 N 周、有界批次）。
         */
        private String compensationCron = "0 30 1 * * ?";

        /**
         * OA-18 站内信事件箱重试 Job 的 cron：默认每 2 分钟一次（afterCommit 已做首次即时投递）。
         */
        private String notifyRetryCron = "30 */2 * * * ?";

    }

}