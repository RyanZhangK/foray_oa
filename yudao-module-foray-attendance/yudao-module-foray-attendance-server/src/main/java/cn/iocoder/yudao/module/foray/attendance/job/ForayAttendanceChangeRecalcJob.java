package cn.iocoder.yudao.module.foray.attendance.job;

import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import com.xxl.job.core.handler.annotation.XxlJob;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 变更重算任务（XXL-Job handler：{@code forayAttendanceChangeRecalcJob}，CHANGE_RECALC 场景 3）。
 *
 * <p>常规路径由数据变更驱动：打卡创建/更正、请假创建/删除、规则新增/修改/删除在事务提交后
 * 调用 {@link ForayAttendanceChangeRecalcService} 重算受影响且已结算的用户周（只产新版本，旧版本只读）。
 * 本 Handler 是运维兜底入口：按回看窗口内已有结算版本的用户周做有界分批重算（规则变更后的补偿式触发）。
 * 不会每分钟全量扫描，也不会为指纹未变的用户周新建版本。
 */
@Component
@Slf4j
public class ForayAttendanceChangeRecalcJob {

    /** XXL-Job 任务名，与调度中心里配置的 JobHandler 保持一致。 */
    public static final String HANDLER_NAME = "forayAttendanceChangeRecalcJob";

    @Resource
    private ForayAttendanceChangeRecalcService changeRecalcService;

    @XxlJob(HANDLER_NAME)
    public void recalc() {
        try {
            execute();
        } catch (Throwable ex) {
            log.error("[changeRecalc][变更重算执行异常]", ex);
        }
    }

    /**
     * 运维兜底入口：对回看窗口内已结算用户周做有界分批变更重算。
     */
    public void execute() {
        log.info("[changeRecalc][场景(CHANGE_RECALC=3) 变更重算开始（窗口内有界分批）]");
        changeRecalcService.recalcForRuleChange();
        log.info("[changeRecalc][变更重算触发完成]");
    }

}
