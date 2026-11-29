package cn.foray.oa.server.controller.admin.feishu;

import cn.foray.oa.server.controller.admin.feishu.vo.ForayFeishuAuthorizeUrlRespVO;
import cn.foray.oa.server.controller.admin.feishu.vo.ForayFeishuCallbackReqVO;
import cn.foray.oa.server.service.feishu.ForayFeishuAuthService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.system.controller.admin.auth.vo.AuthLoginRespVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 飞书 SSO 控制器。
 *
 * <p>路径口径：本类在 {@code cn.foray.oa.server.controller.admin.feishu} 包下，
 * 命中 yudao 的 admin 前缀规则 {@code **.controller.admin.**}，因此实际路径是
 * {@code /admin-api/foray/feishu/**}。
 *
 * <p>三个端点全部 {@link PermitAll}：登录前当然没有令牌。
 * 但 {@code YudaoWebSecurityConfigurerAdapter} 扫 {@code @PermitAll} 依赖
 * {@code RequestMappingHandlerMapping} 已就绪，单体里这个时序不保证，
 * 所以同时在 {@code yudao.security.permit-all-urls} 里显式列了这三条
 * （见 application.yaml 的注释与 tests/test_datasource_config.py 的守卫用例）。
 */
@Tag(name = "管理后台 - 飞书 SSO")
@RestController
@RequestMapping("/foray/feishu")
@Validated
@Slf4j
public class ForayFeishuAuthController {

    @Resource
    private ForayFeishuAuthService feishuAuthService;

    @GetMapping("/authorize-url")
    @PermitAll
    @Operation(summary = "获取飞书授权地址", description = "前端导航到返回的 authorizeUrl；mock=true 时指向本地 mock 端点")
    public CommonResult<ForayFeishuAuthorizeUrlRespVO> getAuthorizeUrl() {
        ForayFeishuAuthService.AuthorizeTicket ticket = feishuAuthService.createAuthorizeTicket();
        ForayFeishuAuthorizeUrlRespVO resp = new ForayFeishuAuthorizeUrlRespVO();
        resp.setAuthorizeUrl(ticket.authorizeUrl());
        resp.setState(ticket.state());
        resp.setMock(ticket.mock());
        resp.setDegradeReason(ticket.degradeReason());
        return success(resp);
    }

    @PostMapping("/callback")
    @PermitAll
    @Operation(summary = "飞书登录回调", description = "用授权码换 yudao accessToken")
    public CommonResult<AuthLoginRespVO> callback(@Valid @RequestBody ForayFeishuCallbackReqVO reqVO) {
        return success(feishuAuthService.login(reqVO.getCode(), reqVO.getState()));
    }

    @GetMapping("/mock-authorize")
    @PermitAll
    @Operation(summary = "飞书登录回调（GET 形态）",
            description = "mock 模式下前端直接请求这里完成登录；真实模式飞书会用 GET 带 code+state 回调")
    public CommonResult<AuthLoginRespVO> mockAuthorize(@RequestParam(value = "code", required = false) String code,
                                                       @RequestParam(value = "state", required = false) String state) {
        // mock 模式没有真实 code，用 state 兜底成非空串；真实模式飞书一定带 code
        String effectiveCode = code == null || code.isBlank() ? "mock-code" : code;
        return success(feishuAuthService.login(effectiveCode, state));
    }

}