package cn.iocoder.yudao.module.foray.attendance.framework.clock;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 模块时钟。
 *
 * <p>打卡时刻<b>只认服务端时钟</b>：前端能改自己的系统时间，服务端不能。
 * 把 {@link Clock} 注入成 Bean 而不是在各处直接调 {@code LocalDateTime.now()}，
 * 好处是单测里塞一个固定时钟就能把「09:00 签到、18:00 签退」这类场景精确复现，
 * 不需要 sleep 也不需要改系统时间。
 *
 * <p>时区固定 Asia/Shanghai，而不是 {@code ZoneId.systemDefault()}：
 * 考勤的「一天」是北京时间的自然日，服务器容器时区是 UTC 也不能改变这个事实
 * （否则半夜 8 点前的打卡会被算到前一天，周结算跟着错）。
 */
@Configuration(proxyBeanMethods = false)
public class ForayAttendanceClockConfiguration {

    @Bean
    public Clock forayAttendanceClock() {
        return Clock.system(ForayAttendanceCalculator.ZONE);
    }

}
