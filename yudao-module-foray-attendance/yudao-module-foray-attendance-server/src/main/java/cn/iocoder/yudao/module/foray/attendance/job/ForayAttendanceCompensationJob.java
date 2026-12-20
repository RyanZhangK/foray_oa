package cn.iocoder.yudao.module.foray.attendance.job;

import cn.iocoder.yudao.framework.tenant.core.job.TenantJob;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.week.vo.ForayAttendanceSettleResultRespVO;
import cn.iocoder.yudao.module.foray.attendance.framework.config.ForayAttendanceSettleProperties;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceWeekServiceImpl;
import com.xxl.job.core.handler.annotation.XxlJob;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 漏算补偿任务（XXL-Job handler：{@code forayAttendanceCompensationJob}，COMPENSATION 场景 2）。
 *
 * <p>与 NORMAL 正常周结算、CHANGE_RECALC 变更重算是三个独立入口：独立 Bean / handler / 参数 / 日志标识。
 * 只回看最近 N 周（默认 8，上限 52），只补算「有考勤数据但尚无任何结算版本」的用户周，
 * 不重算已有版本，每批有界并在结果里给出剩余数量。
 */
@Component
@Slf4j
public class ForayAttendanceCompensationJob {

    /** XXL-Job 任务名，与调度中心里配置的 JobHandler 保持一致。 */
    public static final String HANDLER_NAME = "forayAttendanceCompensationJob";

    @Resource
    private ForayAttendanceWeekServiceImpl weekService;

    @Resource
    private ForayAttendanceSettleProperties settleProperties;

    @XxlJob(HANDLER_NAME)
    @TenantJob
    public void compensate() {
        try {
            execute();
        } catch (Throwable ex) {
            // 不让调度中心把单次失败记成 Job 异常风暴：下一日补偿仍会按指纹/版本幂等续跑
            log.error("[compensation][漏算补偿执行异常，下一日补偿将继续", ex);
        }
    }

    /**
     * 进程内调度入口：每批有界，remaining 留到下一次触发继续补。
     */
    public ForayAttendanceSettleResultRespVO execute() {
        int lookbackWeeks = settleProperties.getCompensationLookbackWeeks();
        int batchSize = settleProperties.getCompensationBatchSize();
        log.info("[compensation][场景(COMPENSATION=2) 漏算补偿开始：回看周数({})，每批上限({})]",
                lookbackWeeks, batchSize);
        ForayAttendanceSettleResultRespVO result = weekService.settleCompensation(lookbackWeeks, batchSize);
        log.info("[compensation][漏算补偿完成：候选用户周 {}，新增版本 {}，复用 {}，失败 {}，剩余未处理 {}]",
                result.getUserTotal(), result.getCreatedVersions(), result.getReusedVersions(),
                result.getFailedUsers(), result.getRemaining());
        return result;
    }

}
