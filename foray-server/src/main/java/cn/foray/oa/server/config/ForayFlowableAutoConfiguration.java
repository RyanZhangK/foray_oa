package cn.foray.oa.server.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Foray 侧 BPM 装配。
 *
 * <p>yudao 的 bpm 模块不是自动配置：{@code BpmFlowableConfiguration} 是普通
 * {@code @Configuration}，靠官方启动类的 {@code scanBasePackages = "${yudao.info.base-package}.module"}
 * 扫进来。本工程的启动类扫的是 {@code cn.iocoder.yudao.module}，名义上也覆盖，
 * 但这里仍显式 {@link Import} 一次，理由是：
 * <ul>
 *   <li>一旦有人改了启动类的 scanBasePackages（比如为了缩小启动耗时），
 *       隐式依赖会静默失效，症状是「启动没报错、但发起流程报流程定义不存在」，很难定位；</li>
 *   <li>显式 Import 让「本工程依赖 bpm 的哪几块」在代码里可读，而不是靠包名巧合。</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Import({
        cn.iocoder.yudao.module.bpm.framework.flowable.config.BpmFlowableConfiguration.class,
        cn.iocoder.yudao.module.bpm.framework.web.config.BpmWebConfiguration.class,
        cn.iocoder.yudao.module.bpm.framework.security.config.SecurityConfiguration.class,
})
public class ForayFlowableAutoConfiguration {

}