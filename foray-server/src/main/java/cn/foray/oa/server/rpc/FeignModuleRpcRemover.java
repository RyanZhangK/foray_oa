package cn.foray.oa.server.rpc;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 单体形态下，把 yudao 各模块内部的 Feign 客户端整段摘掉，改用本地实现。
 *
 * <p>问题出在依赖关系上，不是配置写错：yudao 的业务模块互为 RPC 客户端
 * （{@code @FeignClient(name = "system-server")} 的 {@code PermissionApi}、{@code RoleApi} 等），
 * 同时本进程里又有这些接口的本地实现 {@code PermissionApiImpl}（yudao 特意标了 {@code @Primary}）。
 * Spring Cloud 的 {@code FeignClientsRegistrar} 注册代理时沿用 {@code @FeignClient#primary}
 * 的默认值 {@code true}，于是启动期抛：
 * <pre>
 * NoUniqueBeanDefinitionException: No qualifying bean of type
 *   'cn.iocoder.yudao.module.system.api.permission.PermissionApi' available:
 *   more than one 'primary' bean found among candidates: [permissionApiImpl, PermissionApi]
 * </pre>
 * 官方靠把模块拆成独立进程躲开这件事；本工程按 plan.md 3.1 做模块化单体、不引注册中心
 * （{@code spring.cloud.nacos.discovery.enabled=false}），本地实现才是唯一权威，
 * 所以代理在单体里没有存在意义：留着它只有两种下场 ——
 * 要么和本地实现一起当 primary 候选（上面那个异常），
 * 要么靠 {@code @Primary} 某一方胜出、另一方悄悄变成死代码。
 *
 * <p>为什么不能只把代理降成非 primary：{@code ConfigApiImpl} 这类实现本来就没标
 * {@code @Primary}（它只在官方多进程拓扑里工作），一旦两边都不是 primary，
 * 注入方又会撞上 {@code A component required a single bean, but 2 were found}。
 * 所以只能整段移除代理，让「按类型注入」的唯一解就是本地实现。
 *
 * <p>为什么用 {@link BeanDefinitionRegistryPostProcessor} 而不是在 bean 定义之后改属性：
 * 冲突发生在注入阶段，必须在容器创建任何单例之前把定义摘掉；
 * 这个时机正好在所有 {@code @Import}（含 {@code FeignClientsRegistrar}）执行完之后。
 *
 * <p>RPC 端点不会因此消失：{@code *ApiImpl} 自带 {@code @RestController}，
 * {@link RpcPathPrefixPostProcessor} 再把它们挂到 {@code /rpc-api/**} 下。
 */
@Slf4j
@Component
public class FeignModuleRpcRemover implements BeanDefinitionRegistryPostProcessor {

    /**
     * 需要摘除 Feign 代理的包根。
     *
     * <p>只动 yudao 的模块内 RPC（{@code *.module.*.api}），不碰框架层的
     * {@code *CommonApi} —— 那些在单体里没有本地实现，本来就该由代理提供。
     * 每个被摘掉的代理都必须有同名 {@code *Impl}，见 docs/stage2-procurement-and-bpm.md。
     */
    private static final String[] FEIGN_CLIENT_PACKAGES = {
            "cn.iocoder.yudao.module.system.api",
            "cn.iocoder.yudao.module.infra.api",
            "cn.iocoder.yudao.module.bpm.api",
    };

    /**
     * 从一个 bean 定义里认出它是 Feign 代理的话，移除该定义。
     *
     * @param registry Bean 定义注册表
     * @throws BeansException 注册表操作异常
     */
    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
        int removed = 0;
        for (String beanName : List.copyOf(Arrays.asList(registry.getBeanDefinitionNames()))) {
            BeanDefinition definition = registry.getBeanDefinition(beanName);
            String target = resolveFeignTarget(definition);
            if (target == null || !isYudaoModuleRpc(target)) {
                continue;
            }
            registry.removeBeanDefinition(beanName);
            removed++;
            log.info("[postProcessBeanDefinitionRegistry][已移除 Feign 代理({}) 的 bean({})，改由本地实现提供]",
                    target, beanName);
        }
        log.info("[postProcessBeanDefinitionRegistry][共移除 {} 个模块内 Feign 代理]", removed);
    }

    /**
     * 读出 Feign 代理的目标接口全限定名。
     *
     * <p>Spring Cloud 注册代理时把接口类型写进 {@code factoryBeanObjectType} 属性；
     * 该属性在 {@code getBeanClassName()} 里读不到（那里是 {@code FeignClientFactoryBean}），
     * 所以不能按类名匹配，只能按产物类型匹配。
     *
     * @param definition Bean 定义
     * @return 目标接口全限定名；非 Feign 客户端返回 {@code null}
     */
    private String resolveFeignTarget(BeanDefinition definition) {
        Object attribute = definition.getAttribute("factoryBeanObjectType");
        if (attribute instanceof Class<?> clazz && clazz.isInterface()) {
            return clazz.getName();
        }
        if (attribute instanceof String className && className.contains(".")) {
            return className;
        }
        return null;
    }

    /**
     * 判断该接口是否属于 yudao 的业务模块 RPC 包。
     *
     * @param className 接口全限定名
     * @return 是否属于
     */
    private boolean isYudaoModuleRpc(String className) {
        for (String basePackage : FEIGN_CLIENT_PACKAGES) {
            if (className.startsWith(basePackage + ".")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 无额外动作：移除必须在 bean 定义阶段完成，这里保持空实现以满足接口契约。
     *
     * @param beanFactory 容器工厂
     * @throws BeansException 容器操作异常
     */
    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        // no-op
    }

}