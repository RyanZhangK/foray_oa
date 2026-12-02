package cn.iocoder.yudao.server.security.config;

import cn.iocoder.yudao.server.security.filter.ExternalLoginUserHeaderStripFilter;
import lombok.Data;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;

/**
 * 安全加固配置：阻断外部请求通过自带 {@code login-user} 头伪造身份
 *
 * <p>背景与残余风险见 {@link ExternalLoginUserHeaderStripFilter} 与 {@code docs/dev/login-user-fix.md}。
 *
 * @author foray
 */
@AutoConfiguration
@EnableConfigurationProperties(ForayLoginUserStripAutoConfiguration.ForayLoginUserStripProperties.class)
@ConditionalOnProperty(prefix = "foray.security.login-user-strip", name = "enable", havingValue = "true", matchIfMissing = true)
public class ForayLoginUserStripAutoConfiguration {

    @Bean
    public FilterRegistrationBean<ExternalLoginUserHeaderStripFilter> externalLoginUserHeaderStripFilter(
            ForayLoginUserStripProperties properties) {
        ExternalLoginUserHeaderStripFilter filter =
                new ExternalLoginUserHeaderStripFilter(properties.isTrustRpcHeaders());
        FilterRegistrationBean<ExternalLoginUserHeaderStripFilter> bean = new FilterRegistrationBean<>(filter);
        // 必须早于 Spring Security(-100) 与 TokenAuthenticationFilter(-99)，见 ExternalLoginUserHeaderStripFilter.ORDER
        bean.setOrder(ExternalLoginUserHeaderStripFilter.ORDER);
        bean.addUrlPatterns("/*");
        return bean;
    }

    /**
     * 开关：默认开启；{@code trust-rpc-headers=false} 时连 /rpc-api/** 也剥离（仅用于排查 RPC 身份问题）
     */
    @Data
    @ConfigurationProperties(prefix = "foray.security.login-user-strip")
    public static class ForayLoginUserStripProperties {

        /**
         * 是否启用（默认 true）
         */
        private boolean enable = true;

        /**
         * 是否信任 /rpc-api/** 上由进程内 Feign 产生的 login-user / data-permission-enable 头（默认 true）
         */
        private boolean trustRpcHeaders = true;

    }

}