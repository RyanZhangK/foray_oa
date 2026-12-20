package cn.iocoder.yudao.module.foray.attendance.framework.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 考勤结算调度范围配置（OA-14 / D6）。
 *
 * <p>补偿任务只回看最近 N 周、每批最多处理 M 个用户周，避免演变成全量历史扫描。
 */
@Component
@ConfigurationProperties(prefix = "foray.attendance.settle")
@Data
public class ForayAttendanceSettleProperties {

    /** 漏算补偿回看窗口（周），默认 8 周，上限 52 周。 */
    private int compensationLookbackWeeks = 8;

    /** 漏算补偿每批最多处理的用户周数，默认 200。 */
    private int compensationBatchSize = 200;

}
