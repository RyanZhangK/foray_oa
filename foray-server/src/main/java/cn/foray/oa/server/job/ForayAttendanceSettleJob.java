package cn.foray.oa.server.job;

import cn.foray.oa.module.attendance.business.ForayAttendanceCalculator;
import cn.foray.oa.server.service.attendance.ForayAttendanceService;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 考勤周结算 Job：每周一 00:00（Asia/Shanghai）把上一周的考勤写成绝对值汇总。
 *
 * <p>四个刻意的设计，每条都对应一个踩过的坑：
 * <ol>
 *   <li><b>幂等靠「绝对值 + 唯一键」，不靠「只跑一次」</b>：{@link ForayAttendanceService#settleWeek}
 *       写的是重算结果而不是增量，所以重启、补跑、手动重复触发都不会翻倍；
 *       {@code (user_id, week_start)} 唯一索引是并发下的最后一道闸。</li>
 *   <li><b>结算「上一周」而不是「本周」</b>：周一 00:00 触发时，落到本周的只有刚跨过来的那几秒。
 *       真正要结算的是 {@code weekStartOf(今天) - 7 天}。</li>
 *   <li><b>只在主租户上下文里跑</b>：Job 线程没有登录态，不显式设置 {@code TenantContextHolder} 时
 *       MyBatis 的租户拦截器拿不到租户，读写会落到 tenant 0（阶段 2 的 Flowable 部署踩过同一个坑）。</li>
 *   <li><b>异常只记不回滚整个 Job</b>：单人失败不该让全队当周的账停在半路；
 *       失败周可以在管理端手动调 {@code settleWeek} 补算，因为它本来就是幂等的。</li>
 * </ol>
 *
 * <p>另外提供 {@link #settleNow(LocalDate)} 作为手动补算入口（测试与运维共用），
 * 它与定时触发走完全相同的路径，所以「手动跑出来的」和「自动跑出来的」不会有两套口径。
 */
@Slf4j
@Component
public class ForayAttendanceSettleJob {

    /**
     * 结算锚定的时区：考勤周的分界只在北京时间有意义。
     */
    private static final ZoneId ZONE = ZoneId.of(ForayAttendanceCalculator.ZONE_ID);

    /**
     * 结算所用的租户。Job 线程没有请求上下文，必须显式指定，默认与部署的租户一致。
     */
    @Value("${foray.attendance.tenant-id:1}")
    private Long tenantId;

    /**
     * 是否启用定时触发。测试与本地调试可以关掉，避免与手动补算互相干扰。
     */
    @Value("${foray.attendance.settle.enabled:true}")
    private boolean enabled;

    @Resource
    private ForayAttendanceService attendanceService;

    /**
     * 每周一 00:00（Asia/Shanghai）结算上一周。
     *
     * <p>{@code cron = "0 0 0 * * MON"} 必须配 {@code zone}，否则会跟着 JVM 默认时区跑——
     * 容器里默认是 UTC 时，实际触发时间会变成北京时间周一 08:00，上一周的账就晚算八小时。
     */
    @Scheduled(cron = "0 0 0 * * MON", zone = ForayAttendanceCalculator.ZONE_ID)
    public void settleLastWeek() {
        if (!enabled) {
            log.info("[settleLastWeek][考勤周结算已关闭（foray.attendance.settle.enabled=false），跳过]");
            return;
        }
        LocalDate today = LocalDate.now(ZONE);
        LocalDate lastWeekStart = ForayAttendanceCalculator.weekStartOf(today).minusWeeks(1);
        try {
            int written = settleNow(lastWeekStart);
            log.info("[settleLastWeek][结算完成 weekStart={} 写入={}]", lastWeekStart, written);
        } catch (RuntimeException ex) {
            // 不抛出：定时任务抛异常只会被调度器吞掉并打断本轮其余逻辑，日志里留痕即可
            log.error("[settleLastWeek][结算失败 weekStart={}]", lastWeekStart, ex);
        }
    }

    /**
     * 立即结算某一周（手动补算入口，与定时触发同一条路径）。
     *
     * @param weekStart 目标周起点（任意一天会被归一化到周一）
     * @return 本次写入的行数
     */
    public int settleNow(LocalDate weekStart) {
        Long previous = TenantContextHolder.getTenantId();
        TenantContextHolder.setTenantId(tenantId);
        try {
            return attendanceService.settleWeek(weekStart);
        } finally {
            if (previous == null) {
                TenantContextHolder.clear();
            } else {
                TenantContextHolder.setTenantId(previous);
            }
        }
    }

}