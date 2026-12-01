package cn.foray.oa.server.service.notice;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 通知错误码（段位 {@code 1_100_011_xxx}）。
 *
 * <p>「指定范围越界」不在这里：那种情况复用通用的 {@code 1_100_009_001}
 * 「无权访问该组的数据」，前端已经统一按这个码提示。
 */
public interface ForayNoticeErrorCodes {

    /** 通知不存在或不在我的收件范围内。 */
    ErrorCode NOTICE_NOT_FOUND = new ErrorCode(1_100_011_001, "通知不存在或已被撤销");

    /** 范围内没有可接收的成员。 */
    ErrorCode NOTICE_RECEIVER_EMPTY = new ErrorCode(1_100_011_002, "通知范围内没有可接收的在职成员，未发布");

    /** 按组发布但没选组。 */
    ErrorCode NOTICE_SCOPE_DEPT_REQUIRED = new ErrorCode(1_100_011_003, "按组发布时必须选择通知范围（组）");

    /** 该通知没有投递给我。 */
    ErrorCode NOTICE_NOT_RECEIVED = new ErrorCode(1_100_011_004, "该通知不在我的收件范围内");

}