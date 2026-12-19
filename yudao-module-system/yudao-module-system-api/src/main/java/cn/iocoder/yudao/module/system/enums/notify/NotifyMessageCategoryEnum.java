package cn.iocoder.yudao.module.system.enums.notify;

import cn.hutool.core.util.StrUtil;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 站内信分类枚举（OA-18）
 *
 * <p>「已读」只表示消息被看过：待办的办结状态永远以业务流程实时状态为准，
 * 公告的确认状态永远以公告确认记录为准，都不由站内信已读推导。
 */
@Getter
@AllArgsConstructor
public enum NotifyMessageCategoryEnum {

    /** 公告 */
    NOTICE("NOTICE", "公告"),
    /** 待办：流程/任务实时待处理 */
    TODO("TODO", "待办"),
    /** 提醒：流程结果、日程到点等 */
    REMINDER("REMINDER", "提醒");

    private final String category;
    private final String label;

    /**
     * 按编码解析；未知编码返回 null（由调用方拒绝非法筛选值）
     */
    public static NotifyMessageCategoryEnum of(String category) {
        if (StrUtil.isBlank(category)) {
            return null;
        }
        for (NotifyMessageCategoryEnum value : values()) {
            if (value.category.equals(category)) {
                return value;
            }
        }
        return null;
    }

    public static boolean isValid(String category) {
        return of(category) != null;
    }

}
