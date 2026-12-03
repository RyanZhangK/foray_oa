package cn.iocoder.yudao.server.job;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 开启 Spring 定时任务。
 *
 * <p>与 {@link ForayInProcessJobScheduler} 分开放，是这个类存在的全部理由：
 * 如果 {@code @EnableScheduling} 与 {@code @Scheduled} 挂在同一个类上，这个类就必须在
 * {@code ScheduledAnnotationBeanPostProcessor} 注册之前被实例化（它自己注入了 Job Bean），
 * 启动日志里会出现大量
 * 「is not eligible for getting processed by all BeanPostProcessors ... [threadPoolTaskExecutorBeanPostProcessor]」，
 * 结果是 {@code @Scheduled} 只注册了一部分：实测周结算每分钟准时触发，而提醒 Job 一次都没进过方法体，
 * 且不报任何错。
 *
 * <p>把开关放进独立的 {@code @Configuration}（没有注入任何业务 Bean），
 * 后处理器就能在业务 Bean 之前干净地注册完，两个 {@code @Scheduled} 都正常生效。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ForayJobSchedulingConfiguration {
}