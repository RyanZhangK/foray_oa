package cn.iocoder.yudao.module.foray.attendance.job;

import cn.iocoder.yudao.framework.tenant.core.job.TenantJob;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceSettlementSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import com.xxl.job.core.handler.annotation.XxlJob;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * 周结算定时任务（XXL-Job handler：{@code forayAttendanceSettleJob}）。
 *
 * <p>约定：<b>每周一凌晨</b>触发，结算「上周」（周一 00:00 ~ 周日 24:00）。
 * 为什么不结本周：本周还在进行中，周三结一次、周五再结一次，结论会反复变化，
 * 只会让用户怀疑数字；已经结束的周才有确定的答案。
 *
 * <p>三条兜底：
 * <ol>
 *   <li>重复执行安全：结算本身按「指纹 + 规则」幂等，跑十次与跑一次结果一致（不新增版本）；</li>
 *   <li>失败隔离：单个用户结算抛异常只记进 {@code failed_user_ids}，不影响同批其他人；</li>
 *   <li>行为可见：即使一个人都没结算，也写一条 settlement_log——「Job 跑了但没人有数据」
 *       和「Job 根本没跑」必须能区分。</li>
 * </ol>
 *
 * <p>参数（可选）：
 * <ul>
 *   <li>空 / 解析失败 → 结算<b>整个租户</b>的上一自然周；</li>
 *   <li>{@code yyyy-MM-dd} → 结算整个租户的该周（传该周内任意一天都会归一到周一）；</li>
 *   <li>{@code yyyy-MM-dd,userId} → <b>只结算这一个人</b>的该周，用于线上单个用户数据修正后补算。</li>
 * </ul>
 * 解析失败一律降级为「整租户上一周」并在日志里 warn，绝不因为参数写错就什么都不做。
 */
@Component
@Slf4j
public class ForayAttendanceSettleJob {

    /** XXL-Job 任务名，与调度中心里配置的 JobHandler 保持一致。 */
    public static final String HANDLER_NAME = "forayAttendanceSettleJob";

    @Resource
    private ForayAttendanceWeekServiceImpl weekService;

    @XxlJob(HANDLER_NAME)
    @TenantJob // 遍历所有租户：单组织情况下只有一个租户，多租户时逐个租户上下文执行
    public void settle(String param) {
        SettleParam parsed = parseParam(param);
        log.info("[settle][周结算开始，目标周({})，用户({})，原始参数({})]", parsed.weekStart(), parsed.userId(), param);
        if (parsed.userId() != null) {
            settleSingleUser(parsed.weekStart(), parsed.userId());
            return;
        }
        ForayAttendanceSettleResultRespVO result = weekService.settleWeek(parsed.weekStart(),
                ForayAttendanceSettlementSourceEnum.JOB.getSource());
        // 用 warn 打失败明细：定时任务的失败不应该只躺在表里等别人去查
        if (result.getFailedUsers() != null && result.getFailedUsers() > 0) {
            log.warn("[settle][周({}) 结算完成，但有 {} 人失败：{}]",
                    parsed.weekStart(), result.getFailedUsers(), result.getFailedUserIds());
        } else {
            log.info("[settle][周({}) 结算完成：人数 {}，新增版本 {}，复用 {}]",
                    parsed.weekStart(), result.getUserTotal(), result.getCreatedVersions(), result.getReusedVersions());
        }
    }

    /**
     * 只结算一个用户：走与整租户相同的 {@code settleUserWeek}，所以同样「指纹未变不涨版本」。
     *
     * <p>异常在这里被吞掉并打 error 日志，而不是抛给 XXL-Job：单用户补算失败不应让调度中心
     * 把这次 Job 记成失败并触发告警风暴——真正的结论在日志里，且下次重跑依旧幂等。
     */
    private void settleSingleUser(LocalDate weekStart, Long userId) {
        try {
            ForayAttendanceWeeklySummaryDO summary = weekService.settleUserWeek(userId, weekStart,
                    ForayAttendanceSettlementSourceEnum.JOB.getSource());
            log.info("[settleSingleUser][周({}) 用户({}) 结算完成：版本 {}]", weekStart, userId, summary.getCalculationVersion());
        } catch (Exception ex) {
            log.error("[settleSingleUser][周({}) 用户({}) 结算失败]", weekStart, userId, ex);
        }
    }

    /**
     * 解析 Job 参数。
     *
     * @param param XXL-Job 任务参数，可为空
     * @return 目标周 + 可空的用户编号
     */
    public static SettleParam parseParam(String param) {
        LocalDate today = LocalDate.now(ForayAttendanceCalculator.ZONE);
        LocalDate lastWeek = ForayAttendanceCalculator.lastWeekStart(today);
        if (param == null || param.isBlank()) {
            return new SettleParam(lastWeek, null);
        }
        String[] parts = param.trim().split(",");
        try {
            LocalDate weekStart = parts.length > 0 && !parts[0].isBlank()
                    ? ForayAttendanceCalculator.weekStartOf(LocalDate.parse(parts[0].trim()))
                    : lastWeek;
            Long userId = null;
            if (parts.length > 1 && !parts[1].isBlank()) {
                userId = Long.parseLong(parts[1].trim());
            }
            if (parts.length > 2) {
                log.warn("[parseParam][参数({}) 有多余片段，已忽略]", param);
            }
            return new SettleParam(weekStart, userId);
        } catch (DateTimeParseException | NumberFormatException ex) {
            log.warn("[parseParam][参数({}) 解析失败，降级为整租户上一周({})]", param, lastWeek);
            return new SettleParam(lastWeek, null);
        }
    }

    /**
     * 解析后的 Job 参数。
     *
     * @param weekStart 目标周周一
     * @param userId    只结算该用户；{@code null} 表示整租户
     */
    public record SettleParam(LocalDate weekStart, Long userId) {
    }

}