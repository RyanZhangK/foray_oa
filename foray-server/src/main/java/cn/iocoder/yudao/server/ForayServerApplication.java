package cn.iocoder.yudao.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Foray OA 后端的启动类
 *
 * <p>扫描范围覆盖：
 * <ul>
 *     <li>cn.iocoder.yudao.server：本单体自身的扩展代码</li>
 *     <li>cn.iocoder.yudao.module：system / infra / bpm 平台模块，
 *         以及 foray 自建的 schedule / attendance / procurement 模块</li>
 * </ul>
 */
@SuppressWarnings("SpringComponentScan") // 忽略 IDEA 无法识别 ${yudao.info.base-package}
@SpringBootApplication(scanBasePackages = {"${yudao.info.base-package}.server", "${yudao.info.base-package}.module"})
public class ForayServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ForayServerApplication.class, args);
    }

}