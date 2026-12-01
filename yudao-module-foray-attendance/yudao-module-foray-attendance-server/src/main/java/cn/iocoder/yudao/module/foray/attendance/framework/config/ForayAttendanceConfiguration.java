package cn.iocoder.yudao.module.foray.attendance.framework.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

import cn.iocoder.yudao.module.foray.attendance.framework.clock.ForayAttendanceClockConfiguration;

/**
 * Foray 考勤模块的自动配置入口。
 *
 * <p>通过 META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports 注册，
 * 保证只要 classpath 上有本模块，Clock 等基础 Bean 就一定存在（业务 Bean 走 {@code @Service} 组件扫描）。
 * 后续框架级配置请拆到独立的配置类，在这里 {@link Import} 进来，不要堆在这个类里。
 */
@AutoConfiguration
@Import({ForayAttendanceClockConfiguration.class})
public class ForayAttendanceConfiguration {

}
