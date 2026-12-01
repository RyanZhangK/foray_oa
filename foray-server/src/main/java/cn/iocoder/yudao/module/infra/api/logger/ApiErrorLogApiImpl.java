package cn.iocoder.yudao.module.infra.api.logger;

import cn.iocoder.yudao.framework.common.biz.infra.logger.ApiErrorLogCommonApi;
import cn.iocoder.yudao.framework.common.biz.infra.logger.dto.ApiErrorLogCreateReqDTO;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * platform infra `-api` 实现类的前置占位（Foray 单体专用适配层，不属于为补全类路径而反向依赖 infra-server 内部包）。
 *
 * <p>真实实现仍在上游 infra-server（{@code cn.iocoder.yudao.module.infra.api.logger.ApiErrorLogApiImpl}，
 * 位于该模块内部 `api` 包，不是本模块公开的 `-api` 接口）。平台升级后由平台所有者替换为正式接线，
 * 其它业务模块不得依赖本类。
 *
 * <p>本占位只满足 {@code yudao-framework} 的 {@code GlobalExceptionHandler} / {@code ApiAccessLogFilter}
 * 在启动期所需的 {@link ApiErrorLogCommonApi} 装配；记录错误日志属于旁路能力，失败仅打审计日志，不影响业务链路。
 */
@RestController
public class ApiErrorLogApiImpl implements ApiErrorLogCommonApi {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ApiErrorLogApiImpl.class);

    @Override
    public CommonResult<Boolean> createApiErrorLog(@RequestBody ApiErrorLogCreateReqDTO createDTO) {
        String summary = createDTO == null ? "(null)" : createDTO.getExceptionClassName() + ": " + createDTO.getExceptionMessage();
        LOG.error("[createApiErrorLog][平台 infra 错误日志桥接占位，暂只落本地日志] {}", summary);
        return CommonResult.success(true);
    }
}
