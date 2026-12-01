package cn.foray.oa.server.service.preference;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 个性化偏好错误码（段位 {@code 1_100_012_xxx}）。
 */
public interface ForayPreferenceErrorCodes {

    /** 主题取值非法。 */
    ErrorCode PREFERENCE_THEME_INVALID = new ErrorCode(1_100_012_001, "主题只支持 dark / light");

    /** 密度取值非法。 */
    ErrorCode PREFERENCE_DENSITY_INVALID = new ErrorCode(1_100_012_002, "信息密度只支持 comfortable / compact");

    /** 动效取值非法。 */
    ErrorCode PREFERENCE_MOTION_INVALID = new ErrorCode(1_100_012_003, "动效只支持 full / reduced");

    /** 布局不是合法 JSON 对象。 */
    ErrorCode PREFERENCE_LAYOUT_INVALID = new ErrorCode(1_100_012_004, "工作台布局必须是 JSON 对象文本");

    /** 通知偏好不是合法 JSON。 */
    ErrorCode PREFERENCE_NOTICE_PREFS_INVALID = new ErrorCode(1_100_012_005, "通知偏好必须是合法 JSON 文本");

}