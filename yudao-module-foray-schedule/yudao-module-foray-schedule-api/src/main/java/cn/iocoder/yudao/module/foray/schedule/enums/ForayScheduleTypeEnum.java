package cn.iocoder.yudao.module.foray.schedule.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 日程类型枚举（{@code foray_schedule.type}）。
 *
 * <p>这是本模块「纯时间语义」的核心区分：
 * <ul>
 *   <li>{@link #POINT}：时间点（节点，如「发布会」「提交日」），开始与结束是同一刻；</li>
 *   <li>{@link #PERIOD}：时间段（任务、项目，如「联调周」），必须有结束且结束 &gt; 开始。</li>
 * </ul>
 *
 * @author foray
 */
@Getter
@AllArgsConstructor
public enum ForayScheduleTypeEnum implements ArrayValuable<Integer> {

    POINT(1, "时间点"),
    PERIOD(2, "时间段");

    private final Integer type;

    private final String name;

    @Override
    public Integer[] array() {
        return Arrays.stream(values()).map(ForayScheduleTypeEnum::getType).toArray(Integer[]::new);
    }

    public static ForayScheduleTypeEnum of(Integer type) {
        return Arrays.stream(values())
                .filter(item -> item.type.equals(type))
                .findFirst()
                .orElse(null);
    }

}