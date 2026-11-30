package cn.foray.oa.server.controller.admin.task;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * 流程业务定位相关的错误码。
 *
 * <p>单独一个类而不是塞进 {@code ForayErrorCodeConstants}：那个类已经很长，
 * 而这个域只有两条码，且只在 {@link ForayProcessTargetController} 里用。
 */
public final class ForayProcessTargetErrorCodes {

    /**
     * 流程实例不存在（运行中与历史都查不到）。
     */
    public static final ErrorCode PROCESS_INSTANCE_NOT_FOUND =
            new ErrorCode(1_100_008_001, "流程实例不存在");

    private ForayProcessTargetErrorCodes() {
    }

}