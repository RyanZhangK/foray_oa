package cn.foray.oa.server.framework.feishu.config;

import cn.foray.oa.server.framework.feishu.core.ForayFeishuClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 飞书 SSO 装配。
 *
 * <p>做成独立配置类的理由：飞书是本工程里第一个「有凭据就接、没凭据就降级」的外部集成，
 * 把它的装配集中在一处，后面接飞书通讯录、多维表格导出时可以直接复用同一份
 * {@link ForayFeishuProperties} 与 {@link ForayFeishuClient}，不需要再碰启动类。
 *
 * <p>降级口径：{@link ForayFeishuProperties#isUsable()} 为 false 时不报错、不阻塞启动，
 * 只打一行醒目日志说明缺哪些环境变量，随后所有飞书端点走 mock。
 * 这样开发机、CI、生产可以用同一份代码与配置结构，差别只在环境变量。
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ForayFeishuProperties.class)
public class ForayFeishuConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ForayFeishuClient forayFeishuClient(ForayFeishuProperties properties, ObjectMapper objectMapper) {
        if (properties.isUsable()) {
            log.info("[foray-feishu] 飞书 SSO 已启用：appId 后缀 {}***，回调 {}",
                    suffix(properties.getAppId()), properties.getRedirectUri());
        } else {
            log.warn("[foray-feishu] 飞书 SSO 未配置，自动降级为 mock 登录；缺失配置 {}。"
                            + "补齐环境变量后重启即可切到真实 OAuth，无需改代码。",
                    properties.missingKeys());
        }
        return new ForayFeishuClient(properties, objectMapper);
    }

    private static String suffix(String value) {
        if (value == null || value.length() <= 4) {
            return value == null ? "" : value;
        }
        return value.substring(value.length() - 4);
    }

}