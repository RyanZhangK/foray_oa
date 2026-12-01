package cn.iocoder.yudao.server;

import cn.iocoder.yudao.module.infra.api.logger.ApiErrorLogApiImpl;
import cn.iocoder.yudao.module.system.api.oauth2.OAuth2TokenApiImpl;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Foray 单体部署的「平台 -api 实现类」装配配置：把上游 cloud 版放在各 -server 内部 api 包、靠 Feign 暴露的实现类
 * 统一装配到单体容器中（yudao-framework 的通用 filter/handler 依赖这些 CommonApi 接口）。
 */
@AutoConfiguration
@Import({cn.iocoder.yudao.module.infra.api.logger.ApiErrorLogApiImpl.class,cn.iocoder.yudao.module.system.api.oauth2.OAuth2TokenApiImpl.class})
public class ForayApiImportConfiguration {
}
