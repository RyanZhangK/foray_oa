package cn.iocoder.yudao.module.foray.schedule.framework.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * Foray 日程模块的自动配置（占位）。
 *
 * <p>通过 META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 注册，
 * 保证即使本模块暂无业务 Bean，也能被单体拾取并出现在启动日志中。
 * 后续业务 Bean 请拆到独立配置类，不要在此处堆砌。
 */
@AutoConfiguration
public class ForayScheduleConfiguration {

}
