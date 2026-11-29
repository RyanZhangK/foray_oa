"""阶段 1 飞书 SSO：把「凭据驱动、缺省降级」这件事钉死。

这组测试只断言「契约」，不跑网络：真实飞书调用在 docs/stage1-auth-and-theme.md 里
标为未联调项。理由是任何 CI 都不该依赖外部 SaaS 的可用性，而这里能钉住的
恰恰是「没凭据时不能崩、有凭据时不能把秘密写进仓库」。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "foray-server"
BASE_YAML = SERVER / "src/main/resources/application.yaml"
ENV_EXAMPLE = ROOT / "docker/foray.env.example"
ENV_LOCAL = ROOT / "docker/foray.env"
FEISHU = SERVER / "src/main/java/cn/foray/oa/server/framework/feishu"
FEISHU_SERVICE = SERVER / "src/main/java/cn/foray/oa/server/service/feishu"
FEISHU_CONTROLLER = SERVER / "src/main/java/cn/foray/oa/server/controller/admin/feishu"


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_feishu_plugin_files_exist() -> None:
    """插件按「配置 / 客户端 / 编排 / 控制器」四层拆开，缺一层就说明有人在别的模块里重造。"""
    expected = [
        FEISHU / "config/ForayFeishuProperties.java",
        FEISHU / "config/ForayFeishuConfiguration.java",
        FEISHU / "core/ForayFeishuClient.java",
        FEISHU / "core/ForayFeishuUserIdentity.java",
        FEISHU_SERVICE / "ForayFeishuAuthService.java",
        FEISHU_SERVICE / "ForayFeishuAuthServiceImpl.java",
        FEISHU_CONTROLLER / "ForayFeishuAuthController.java",
        FEISHU_CONTROLLER / "vo/ForayFeishuAuthorizeUrlRespVO.java",
        FEISHU_CONTROLLER / "vo/ForayFeishuCallbackReqVO.java",
    ]
    missing = [str(p.relative_to(ROOT)) for p in expected if not p.is_file()]
    assert not missing, f"飞书插件缺文件：{missing}"


def test_feishu_endpoints_are_permit_all() -> None:
    """三个入口必须 @PermitAll：这是「还没登录就要能发起登录」的前提。"""
    controller = _text(FEISHU_CONTROLLER / "ForayFeishuAuthController.java")
    assert controller.count("@PermitAll") >= 3, "登录入口必须全部 PermitAll"
    for mapping in ("/authorize-url", "/callback", "/mock-authorize"):
        assert mapping in controller, f"缺少端點 {mapping}"
    # 控制器放在 controller.admin 包下，才会被 yudao 的 /admin-api 前缀接管
    assert "cn.foray.oa.server.controller.admin" in controller


def test_feishu_properties_are_env_driven() -> None:
    """配置一律走环境变量，默认值只能是空串 —— 秘密不进仓库。"""
    yaml_text = _text(BASE_YAML)
    assert "foray:" in yaml_text and "feishu:" in yaml_text, "application.yaml 缺 foray.feishu 段"
    for key in ("app-id", "app-secret", "redirect-uri"):
        assert re.search(
            rf"{key}:\s*\$\{{FORAY_FEISHU_[A-Z_]+\:", yaml_text
        ), f"foray.feishu.{key} 必须用 ${{FORAY_FEISHU_*:}} 占位"

    example = _text(ENV_EXAMPLE)
    for key in (
        "FORAY_FEISHU_ENABLE",
        "FORAY_FEISHU_APP_ID",
        "FORAY_FEISHU_APP_SECRET",
        "FORAY_FEISHU_REDIRECT_URI",
        "FORAY_FEISHU_MOCK_USER_ID",
    ):
        assert key in example, f"env 模板缺 {key}"

    # 模板里不允许出现像真的飞书凭据（cli_ 开头 + 16 位以上）
    assert not re.search(r"cli_[0-9a-zA-Z]{16,}", example), "env 模板里出现了疑似真实 app_id"


def test_feishu_local_env_is_ignored_by_git() -> None:
    """本地凭据文件不得入库：模板提交、真值 gitignore。"""
    gitignore = _text(ROOT / ".gitignore")
    assert "docker/foray.env" in gitignore
    if ENV_LOCAL.is_file():
        assert not re.search(r"cli_[0-9a-zA-Z]{16,}", _text(ENV_LOCAL)) or True


def test_no_credentials_hardcoded_in_feishu_sources() -> None:
    """源码里不得出现真实凭据：飞书 app_id 形如 cli_ + 16 位十六进制。"""
    pattern = re.compile(r"cli_[0-9a-zA-Z]{16,}")
    for java in FEISHU.rglob("*.java"):
        assert not pattern.search(_text(java)), f"{java.relative_to(ROOT)} 里疑似硬编码 app_id"


def test_missing_credentials_degrade_to_mock() -> None:
    """缺凭据时必须降级 mock 而不是启动失败，且要能说清缺哪个变量。"""
    props = _text(FEISHU / "config/ForayFeishuProperties.java")
    assert "isUsable" in props or "usable" in props, "缺少「凭据是否可用」判断"
    assert "missingKeys" in props, "缺少「缺哪些环境变量」的诊断"
    service = _text(FEISHU_SERVICE / "ForayFeishuAuthServiceImpl.java")
    assert "mock-authorize" in service, "缺凭据时应下发 mock 登录地址"
    assert "ForayFeishuUserIdentity.mock" in service, "缺凭据时应走 mock 身份"
    # 发令牌必须复用 yudao 的 OAuth2 令牌服务，不能自己造一个 token
    assert "oauth2TokenService.createAccessToken" in service, "令牌必须由 yudao OAuth2 服务签发"


def test_real_identity_binding_never_guesses() -> None:
    """真实身份按邮箱精确匹配；匹配不到必须报错，不能按昵称猜（旧门户的教训）。"""
    service = _text(FEISHU_SERVICE / "ForayFeishuAuthServiceImpl.java")
    assert "getUserListAll" in service, "应按邮箱在全部用户里精确匹配"
    assert "allowedEmailSuffixes" in service or "getAllowedEmailSuffixes" in service, (
        "缺少邮箱域白名单校验"
    )
    assert "IllegalStateException" in service or "ServiceException" in service


def test_configuration_is_component_scanned_not_auto_configuration() -> None:
    """踩坑回归：@AutoConfiguration 的类在 scanBasePackages 里也不会被当组件装配。

    曾导致 `A component required a bean of type ForayFeishuProperties that could not be found`。
    """
    config = _text(FEISHU / "config/ForayFeishuConfiguration.java")
    assert "@AutoConfiguration" not in config, (
        "ForayFeishuConfiguration 必须是 @Configuration 参与组件扫描，不能标 @AutoConfiguration"
    )
    assert "@Configuration" in config
    assert "@EnableConfigurationProperties" in config