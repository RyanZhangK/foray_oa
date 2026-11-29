package cn.foray.oa.server.config;

import cn.iocoder.yudao.framework.mybatis.config.YudaoMybatisAutoConfiguration;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * 把 Foray 自己的 Mapper 也纳入扫描。
 *
 * <p>yudao 的 {@code YudaoMybatisAutoConfiguration} 用
 * {@code @MapperScan("${yudao.info.base-package}")}（即 {@code cn.iocoder.yudao}）扫 Mapper，
 * 只覆盖官方包根；而本工程的 Mapper 在 {@code cn.foray.oa.server.dal.mysql} 下。
 * 官方那个类上的 {@code @MapperScan} 不开放给子类扩展，所以这里单独声明一个
 * 只扫 {@code cn.foray.oa} 的自动配置——两个 {@code MapperScan} 并存是 MyBatis 支持的行为。
 *
 * <p>注意：不要试图用 {@code scanBasePackages} 或组件扫描解决，Mapper 是接口，
 * 必须由 {@code @MapperScan} 注册代理。
 */
@AutoConfiguration(before = YudaoMybatisAutoConfiguration.class)
@MapperScan(value = "cn.foray.oa", annotationClass = Mapper.class,
        lazyInitialization = "${mybatis.lazy-initialization:false}")
public class ForayMybatisAutoConfiguration {
}
