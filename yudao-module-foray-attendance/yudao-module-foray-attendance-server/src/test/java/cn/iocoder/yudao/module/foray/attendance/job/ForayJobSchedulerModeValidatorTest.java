package cn.iocoder.yudao.module.foray.attendance.job;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 调度源互斥校验（OA-14 / D6）：xxl.job.enabled 与 foray.scheduler.in-process.enabled 不得同时为 true。
 */
class ForayJobSchedulerModeValidatorTest {

    @Test
    @DisplayName("同时开启两种调度源：启动校验抛 IllegalStateException，并指明两个属性与处理建议")
    void bothEnabledFailsFast() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> ForayJobSchedulerModeValidator.validate(true, true));
        assertTrue(ex.getMessage().contains("xxl.job.enabled"), ex.getMessage());
        assertTrue(ex.getMessage().contains("foray.scheduler.in-process.enabled"), ex.getMessage());
        assertTrue(ex.getMessage().contains("不能同时开启"), ex.getMessage());
    }

    @Test
    @DisplayName("二选一或都关闭：允许启动（都关闭仅告警，不自动触发）")
    void exactlyOneOrNoneIsAllowed() {
        assertDoesNotThrow(() -> ForayJobSchedulerModeValidator.validate(true, false));
        assertDoesNotThrow(() -> ForayJobSchedulerModeValidator.validate(false, true));
        assertDoesNotThrow(() -> ForayJobSchedulerModeValidator.validate(false, false));
    }

}
