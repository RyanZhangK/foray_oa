package cn.iocoder.yudao.module.foray.schedule.framework.rpc.config;

import cn.iocoder.yudao.module.foray.schedule.api.reminder.ForayScheduleReminderApi;
import cn.iocoder.yudao.module.foray.schedule.api.schedule.ForayScheduleApi;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * foray-schedule 的 Feign 客户端装配。
 *
 * <p>本模块自己定义的 {@code ForayScheduleApi / ForayScheduleReminderApi} 也是 {@code @FeignClient}，
 * 单体部署下需要显式注册，否则 Spring 不会为它们生成代理。扫描范围只列这两个接口所在的包，
 * 不写 {@code cn.iocoder.yudao.module}，避免把别的模块的 Feign 客户端重复注册。
 *
 * <p>被别的模块调用（attendance / procurement）时，对方只需在 yudao-module-foray-schedule-api 上
 * 加 {@code @EnableFeignClients(clients = ForayScheduleApi.class)}，不必依赖本类。
 *
 * @author foray
 */
@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {ForayScheduleApi.class, ForayScheduleReminderApi.class})
public class ForayScheduleRpcConfiguration {

}