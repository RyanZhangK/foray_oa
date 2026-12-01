package cn.iocoder.yudao.module.foray.schedule.enums;

import cn.iocoder.yudao.framework.common.enums.RpcConstants;

/**
 * foray-schedule 模块 API 常量。
 */
public class ApiConstants {

    /**
     * 服务名：与 foray-server 的 {@code spring.application.name} 保持一致
     */
    public static final String NAME = "foray-server";

    public static final String PREFIX = RpcConstants.RPC_API_PREFIX + "/foray/schedule";

    public static final String VERSION = "1.0.0";

}