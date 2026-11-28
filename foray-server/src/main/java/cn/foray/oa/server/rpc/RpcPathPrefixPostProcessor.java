package cn.foray.oa.server.rpc;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 给各模块的 RPC 控制器补 {@code /rpc-api/{system|infra}} 前缀。
 *
 * <p>为什么需要：yudao 的模块之间通过 Feign 互调（校验 token、查角色、写访问日志、取部门等），
 * 客户端走服务名 {@code system-server} / {@code infra-server} + 负载均衡。官方部署把模块拆成
 * 独立进程，由 Nacos 提供实例；本工程按 plan.md 3.1 的硬约束做模块化单体、不引注册中心，
 * 于是在 {@code application.yaml} 里用 {@code spring.cloud.openfeign.client.config.*.url}
 * 把服务名指回本进程。但 Feign 调的是 {@code /rpc-api/...}，而 yudao 在
 * {@code YudaoWebAutoConfiguration#webMvcRegistrations} 里只配了 {@code /admin-api}
 * 与 {@code /app-api} 两档，所以 RPC 控制器得额外补一档。
 *
 * <p>为什么用 {@link BeanPostProcessor} 而不是自己声明一个 {@code WebMvcRegistrations}：
 * 后者是个普通 {@code @Bean}（没有 {@code @ConditionalOnMissingBean}），容器里出现两个
 * {@code WebMvcRegistrations} 时 Boot 只取其中一个，会连带把 yudao 自己的 admin/app 前缀
 * 丢掉（实测症状：{@code AppAreaController} 与 {@code AreaController} 同时映射到
 * {@code /system/area/tree}，报 {@code Ambiguous mapping}）。这里改成在 yudao 配好的
 * {@code RequestMappingHandlerMapping} 上追加前缀，原有权重保持不变。
 */
@Component
public class RpcPathPrefixPostProcessor implements BeanPostProcessor {

    private static final AntPathMatcher MATCHER = new AntPathMatcher(".");

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (!(bean instanceof RequestMappingHandlerMapping mapping)) {
            return bean;
        }
        Map<String, Predicate<Class<?>>> prefixes = new LinkedHashMap<>(mapping.getPathPrefixes());
        prefixes.putIfAbsent("/rpc-api/system",
                clazz -> clazz.isAnnotationPresent(RestController.class)
                        && MATCHER.match("cn.iocoder.yudao.module.system.api.**", clazz.getPackage().getName()));
        prefixes.putIfAbsent("/rpc-api/infra",
                clazz -> clazz.isAnnotationPresent(RestController.class)
                        && MATCHER.match("cn.iocoder.yudao.module.infra.api.**", clazz.getPackage().getName()));
        mapping.setPathPrefixes(prefixes);
        return bean;
    }

}