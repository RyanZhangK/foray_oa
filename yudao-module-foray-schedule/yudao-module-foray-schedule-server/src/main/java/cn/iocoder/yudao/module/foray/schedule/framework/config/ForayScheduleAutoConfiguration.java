package cn.iocoder.yudao.module.foray.schedule.framework.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * foray 日程模块的自动装配入口。
 *
 * <p>foray 的模块不挂在基座聚合 pom 下（基座根 pom 不可改），因此 {@code foray-server}
 * 需要以依赖的方式把本 jar 引进来，并用 {@code @Import({})} 显式导入本类，
 * 或者直接 {@code @SpringBootApplication(scanBasePackages = "cn.iocoder.yudao")} 扫描到本类。
 * 两种方式都只依赖一个入口类，避免平台侧一个个列 bean。
 *
 * <p>扫描范围刻意只含本模块包：不能顺手扫 {@code cn.iocoder.yudao.module}，
 * 否则会把别的模块的 controller / service 一起拉进来。
 */
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "cn.iocoder.yudao.module.foray.schedule")
@Import({ForaySchedulePermissionConfiguration.class, cn.iocoder.yudao.module.foray.schedule.framework.rpc.config.ForayScheduleRpcConfiguration.class})
public class ForayScheduleAutoConfiguration {
}