package cn.iocoder.yudao.module.foray.schedule.service.time;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;

import java.util.Arrays;
import java.util.Set;

/**
 * 日程状态口径（对应旧 {@code ForayTaskStatusEnum}，纯枚举，无 Spring 依赖）。
 *
 * <p>存在两套「状态」，不要混用：
 * <ul>
 *   <li><b>落库状态</b>：{@code foray_schedule.status}，只回答「这件事还作不作数」——
 *       正常 / 已取消。<b>不是</b>导出到前端的展示态；</li>
 *   <li><b>展示进度</b>：待进行 / 进行中 / 已结束 / 已取消，由开始 / 结束时间<b>派生</b>，
 *       不落库（见 {@link #derive(Integer, Long, Long, long)}），
 *       避免「派生状态落库就得跑定时任务刷新、任务漏跑数据就与事实不符」。</li>
 * </ul>
 *
 * <p>「参与逾期 / 临期 / 提醒」判定的「仍有效」集合只含 {@link #NORMAL}：
 * 已取消的日程没有截止概念，绝不能继续提醒或算逾期。
 */
public enum ForayScheduleStatusEnum implements ArrayValuable<Integer> {

    NORMAL(1, "正常"),
    CANCELLED(2, "已取消");

    private final int value;

    private final String label;

    /**
     * 默认状态：新建日程默认「正常」。
     */
    public static final ForayScheduleStatusEnum DEFAULT = NORMAL;

    /**
     * 展示态：已取消。
     */
    public static final String DISPLAY_CANCELLED = "已取消";
    /**
     * 展示态：待进行。
     */
    public static final String DISPLAY_PENDING = "待进行";
    /**
     * 展示态：进行中。
     */
    public static final String DISPLAY_IN_PROGRESS = "进行中";
    /**
     * 展示态：已结束。
     */
    public static final String DISPLAY_FINISHED = "已结束";

    /**
     * 「仍有效」集合：参与逾期 / 临期 / 提醒统计的落库状态。
     */
    public static final Set<Integer> EFFECTIVE_STATUSES = Set.of(NORMAL.value);

    ForayScheduleStatusEnum(int value, String label) {
        this.value = value;
        this.label = label;
    }

    public int getValue() {
        return value;
    }

    public String getLabel() {
        return label;
    }

    @Override
    public Integer[] array() {
        return Arrays.stream(values()).map(ForayScheduleStatusEnum::getValue).toArray(Integer[]::new);
    }

    /**
     * 按数值换算；空值或未知值回落 {@link #DEFAULT}。
     */
    public static ForayScheduleStatusEnum of(Integer value) {
        if (value == null) {
            return DEFAULT;
        }
        return Arrays.stream(values())
                .filter(item -> item.value == value)
                .findFirst()
                .orElse(DEFAULT);
    }

    /**
     * 落库状态是否仍有效（参与逾期 / 临期 / 提醒统计）。
     */
    public static boolean isEffective(Integer status) {
        return status != null && EFFECTIVE_STATUSES.contains(status);
    }

    /**
     * 派生展示态：把「正常 / 已取消」映射成用户看得懂的进度词。
     *
     * @param status     落库状态
     * @param startMillis 开始时刻（epoch 毫秒），null 视为未知
     * @param endMillis   结束时刻（epoch 毫秒），可为 null（瞬时日程或未填结束）
     * @param nowMillis   当前时刻（epoch 毫秒），由调用方传入，便于测试
     * @return 待进行 / 进行中 / 已结束 / 已取消
     */
    public static String derive(Integer status, Long startMillis, Long endMillis, long nowMillis) {
        if (of(status) == CANCELLED) {
            return DISPLAY_CANCELLED;
        }
        if (startMillis == null) {
            return DISPLAY_PENDING;
        }
        if (nowMillis < startMillis) {
            return DISPLAY_PENDING;
        }
        long boundary = endMillis != null ? endMillis : startMillis;
        return nowMillis <= boundary ? DISPLAY_IN_PROGRESS : DISPLAY_FINISHED;
    }

}