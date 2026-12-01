package cn.iocoder.yudao.module.foray.schedule.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 日程提醒状态枚举（{@code foray_schedule_reminder.status}）。
 *
 * <p>状态机严格单向，只有两条合法迁移路径：
 * <pre>
 *   PENDING(0) --抢占--> SENDING(1) --发送成功--> SENT(2)
 *                                   \--发送失败--> FAILED(3) --到点重试--> PENDING(0)
 * </pre>
 * 另有一条终止路径：{@code PENDING/FAILED → CANCELLED(4)}（日程被取消、删除或改期时作废旧提醒）。
 * 任何「SENT / CANCELLED → 其它」的迁移都是重入 bug：幂等靠「抢占只认 PENDING」来挡。
 *
 * @author foray
 */
@Getter
@AllArgsConstructor
public enum ForayReminderStatusEnum implements ArrayValuable<Integer> {

    PENDING(0, "待发送"),
    SENDING(1, "发送中"),
    SENT(2, "已发送"),
    FAILED(3, "发送失败"),
    CANCELLED(4, "已取消");

    private final Integer status;

    private final String name;

    @Override
    public Integer[] array() {
        return Arrays.stream(values()).map(ForayReminderStatusEnum::getStatus).toArray(Integer[]::new);
    }

    public static ForayReminderStatusEnum of(Integer status) {
        return Arrays.stream(values())
                .filter(item -> item.status.equals(status))
                .findFirst()
                .orElse(null);
    }

}