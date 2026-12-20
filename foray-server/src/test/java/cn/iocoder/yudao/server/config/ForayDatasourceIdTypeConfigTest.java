package cn.iocoder.yudao.server.config;

import cn.iocoder.yudao.framework.mybatis.config.IdTypeEnvironmentPostProcessor;
import com.baomidou.mybatisplus.annotation.DbType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 部署 profile 的主键策略：动态数据源必须声明 primary，IdTypeEnvironmentPostProcessor 才能按
 * MySQL 把全局 id-type 从 NONE 改成 AUTO。否则 @TableId 依赖全局策略的平台 DO（公告、用户等）
 * 插入后拿不到自增主键，后续按主键写入时失败。
 */
class ForayDatasourceIdTypeConfigTest {

    private static StandardEnvironment profile(String... extra) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<String> files = new java.util.ArrayList<>(List.of("application.yaml"));
        files.addAll(List.of(extra));
        for (String file : files) {
            for (PropertySource<?> source : loader.load(file, new ClassPathResource(file))) {
                environment.getPropertySources().addLast(source);
            }
        }
        return environment;
    }

    @Test
    void nasProfileResolvesMySqlAndAutoIncrementIds() throws IOException {
        StandardEnvironment environment = profile("application-nas.yaml");
        assertEquals(DbType.MYSQL, IdTypeEnvironmentPostProcessor.getDbType(environment),
                "nas profile 缺少 spring.datasource.dynamic.primary，主键策略会停留在 NONE");
        new IdTypeEnvironmentPostProcessor().postProcessEnvironment(environment, null);
        assertEquals("AUTO", environment.getProperty("mybatis-plus.global-config.db-config.id-type"));
    }

    @Test
    void localProfileResolvesMySqlAndAutoIncrementIds() throws IOException {
        StandardEnvironment environment = profile("application-local.yaml");
        assertEquals(DbType.MYSQL, IdTypeEnvironmentPostProcessor.getDbType(environment));
        new IdTypeEnvironmentPostProcessor().postProcessEnvironment(environment, null);
        assertEquals("AUTO", environment.getProperty("mybatis-plus.global-config.db-config.id-type"));
    }
}
