package cn.foray.oa.server;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Foray OA 单体启动类。
 *
 * <p>扫描范围覆盖启动类自身包与 {@code cn.foray.oa.module} 下的全部自建模块，
 * 以及官方 yudao 模块的包——模块化单体的聚合点就在这里，foray-module-* 之间不互相依赖。
 *
 * <p>{@code excludeName} 预留了 RPC 相关自动配置的关闭位：本轮是单体，不引注册中心与网关，
 * 真正引入 spring-cloud-alibaba 后再按需打开（plan.md 3.1 的硬约束）。
 */
@SpringBootApplication(scanBasePackages = {"cn.foray.oa.server", "cn.foray.oa.module", "cn.iocoder.yudao.module"})
public class ForayServerApplication {

    public static void main(String[] args) {
        run(args);
    }

    /**
     * 抽出静态入口，方便在同 JVM 里反复启动做集成验证；行为与 {@code main} 完全一致。
     */
    public static ConfigurableApplicationContext run(String... args) {
        SpringApplication application = new SpringApplication(ForayServerApplication.class);
        application.setBannerMode(Banner.Mode.OFF);
        return application.run(args);
    }

}