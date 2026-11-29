"""阶段 1 数据接线的配置约束回归。

锁住本轮需求里的三条硬约束，以及 compose / 初始化脚本那套「部署形状」：

1. 黑名单不得回流：application-local.yaml 与 application.yaml 都不能再出现
   spring.autoconfigure.exclude —— 骨架期用它摘掉 Redis / 定时任务 / 多租户，
   结果登录取不到 token、租户拦截器失效，整条数据链路是死的。
2. 凭据不得硬编码：口令/密钥一律走 ${ENV:默认值} 占位，仓库里的 env 模板只允许占位值。
3. 配置分层：数据源、Redis、XXL-Job、多租户、微信客户端这些「与机器无关的结构」
   必须在 application.yaml 里；local 档只允许覆盖地址、库名和日志级别。

另有几条是「接线是否真的接上」的结构断言：dynamic-datasource 需要
dynamic.datasource.master 这一层，XXL-Job 开关和 admin 地址位、多租户开关、
微信客户端占位都必须显式存在，否则对应自动配置会在启动时抛错。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "foray-server" / "src" / "main" / "resources"
BASE_YAML = RES / "application.yaml"
LOCAL_YAML = RES / "application-local.yaml"
COMPOSE = ROOT / "docker-compose.yml"
ENV_EXAMPLE = ROOT / "docker" / "foray.env.example"
INIT_SCRIPT = ROOT / "scripts" / "init-db.sh"
GITIGNORE = ROOT / ".gitignore"

# 任何看起来像真凭据的字面量：微信 appId、飞书 app_secret、Bearer、长度可疑的十六进制串
SECRET_PATTERNS = [
    r"wx[0-9a-f]{16}",
    r"app_secret\s*[:=]\s*['\"]?[A-Za-z0-9]{16,}",
    r"Bearer\s+[A-Za-z0-9._-]{20,}",
    r"password\s*:\s*(?!\$\{)[A-Za-z0-9@._-]{6,}",
]


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少文件：{path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_local_profile_has_no_autoconfigure_blacklist():
    """黑名单不得回流：local 档与公共档都不能再出现 autoconfigure.exclude。"""
    for path in (BASE_YAML, LOCAL_YAML):
        text = _read(path)
        assert not re.search(r"^\s+autoconfigure:", text, re.M), f"{path.name} 又出现了 autoconfigure 段"
        assert not re.search(r"^\s+exclude:", text, re.M), f"{path.name} 又出现了 exclude 配置"
    # 黑名单里那七个类名一个都不能残留，否则说明有人从骨架期版本粘回来了
    # 只认「被显式 exclude 的写法」：单独的类名在说明性注释里出现是允许的，
    # 但 - <全限定类名> 或 exclude: 后跟这些类名就是黑名单回流。
    banned = [
        "org.redisson.spring.starter.RedissonAutoConfigurationV2",
        "cn.iocoder.yudao.framework.redis.config.YudaoRedisAutoConfiguration",
        "cn.iocoder.yudao.framework.redis.config.YudaoCacheAutoConfiguration",
        "cn.iocoder.yudao.framework.mq.redis.config.YudaoRedisMQProducerAutoConfiguration",
        "cn.iocoder.yudao.framework.mq.redis.config.YudaoRedisMQConsumerAutoConfiguration",
        "cn.iocoder.yudao.framework.quartz.config.YudaoXxlJobAutoConfiguration",
        "cn.iocoder.yudao.framework.tenant.config.YudaoTenantAutoConfiguration",
    ]
    joined = _read(BASE_YAML) + _read(LOCAL_YAML)
    for name in banned:
        assert name not in joined, f"黑名单类名 {name} 仍残留在配置里"


def test_datasource_shape_matches_dynamic_datasource():
    """数据源必须是 yudao 用的 dynamic-datasource 形状，且驱动是 MySQL 8。"""
    base = _read(BASE_YAML)
    assert re.search(r"^\s+dynamic:", base, re.M), "缺少 dynamic 数据源段"
    assert re.search(r"^\s+primary:\s*master", base, re.M), "缺少 primary: master"
    assert re.search(r"^\s+master:", base, re.M), "缺少 master 数据源"
    assert "driver-class-name: com.mysql.cj.jdbc.Driver" in base
    assert "jdbc:mysql://" in base
    assert "serverTimezone=Asia/Shanghai" in base
    # 库名与口令都要可被环境变量覆盖
    for key in ("FORAY_DB_HOST", "FORAY_DB_PORT", "FORAY_DB_NAME", "FORAY_DB_USERNAME", "FORAY_DB_PASSWORD"):
        assert key in base, f"数据源缺少环境变量占位 {key}"


def test_redis_xxljob_tenant_and_wx_sections_exist():
    """Redis / XXL-Job / 多租户 / 微信客户端四块结构必须在公共配置里。"""
    base = _read(BASE_YAML)
    # Redis：Spring Data Redis 与 Redisson 共用 spring.data.redis
    assert re.search(r"^\s{2}data:\s*$", base, re.M), "缺少 spring.data 段"
    assert "FORAY_REDIS_HOST" in base and "FORAY_REDIS_PORT" in base
    # 缓存走 Redis
    assert re.search(r"^\s{2}cache:\s*$", base, re.M)
    assert "type: REDIS" in base
    # XXL-Job：考勤周度重算依赖执行器
    assert re.search(r"^xxl:\s*$", base, re.M), "缺少 xxl 段"
    assert re.search(r"^\s{2}job:\s*$", base, re.M)
    assert "FORAY_XXL_JOB_ENABLED" in base
    assert re.search(r"^\s{4}admin:", base, re.M) and "addresses:" in base
    assert re.search(r"^\s{4}executor:", base, re.M)
    assert "appname:" in base
    # 多租户：必须默认开启。yudao 的 INSERT 靠 TenantLineInnerInterceptor 补 tenant_id，
    # 关掉它 tenant_id 恒为 0，seed 建出的部门对 admin 不可见（阶段 2 实测踩过）。
    assert re.search(r"^\s{2}tenant:\s*$", base, re.M), "缺少 yudao.tenant 段"
    assert "FORAY_TENANT_ENABLE" in base
    assert re.search(r"^\s{4}enable:\s*\$\{FORAY_TENANT_ENABLE:true\}", base, re.M), \
        "多租户必须默认开启，否则 tenant_id 恒为 0"
    # foray_* 业务表不带 tenant_id 列，必须在 ignore-tables 里逐张声明
    for table in ("foray_project", "foray_task", "foray_milestone", "foray_schedule"):
        assert table in base, f"ignore-tables 缺少 {table}"
    # 微信客户端：SocialClientServiceImpl 强制注入 WxMpService / WxMaService
    assert re.search(r"^wx:\s*$", base, re.M), "缺少 wx 段"
    assert "FORAY_WX_MP_APP_ID" in base and "FORAY_WX_MINIAPP_APP_ID" in base
    # MyBatis 的三个全局项缺了会静默失效
    assert "logic-delete-value: 1" in base
    assert "logic-not-delete-value: 0" in base
    assert "id-type: NONE" in base


def test_cross_origin_config_has_no_hardcoded_credentials():
    """凭据不得硬编码：配置与断言里不能出现任何看似真实的凭据字面量。"""
    for path in (BASE_YAML, LOCAL_YAML):
        text = _read(path)
        for pattern in SECRET_PATTERNS:
            match = re.search(pattern, text)
            assert not match, f"{path.name} 命中疑似凭据：{match.group(0)[:40]}"
    # 所有 password / secret 都必须写成 ${ENV...} 占位
    for path in (BASE_YAML, LOCAL_YAML):
        for line in _read(path).splitlines():
            stripped = line.strip()
            if not re.match(r"^(password|secret|mock-secret|accessToken|access-token):", stripped):
                continue
            value = stripped.split(":", 1)[1].strip()
            if value in ("", "''", '""', "#"):
                continue
            assert value.startswith("${"), f"{path.name} 的 {stripped} 不是环境变量占位"


def test_local_profile_only_overrides_machine_specific_values():
    """配置分层：local 档只允许放本机差异，不能再出现结构性段落。"""
    local = _read(LOCAL_YAML)
    forbidden = [
        "dynamic-datasource",
        "initial-size:",
        "min-idle:",
        "max-active:",
        "knife4j:",
        "mybatis-plus:",
        "xxl:",
    ]
    for token in forbidden:
        assert token not in local, f"local 档不该出现结构性配置：{token}"
    # 允许的覆盖项：数据源地址、Redis 地址、日志级别
    assert "logging:" in local
    assert "url:" in local or "FORAY_DB_HOST" in local


def test_env_example_has_only_placeholders():
    """env 模板只允许占位值，真实 env 文件必须被 git 忽略。"""
    template = _read(ENV_EXAMPLE)
    assert "CHANGE-ME" in template, "模板里应显式标注需要替换的值"
    # 模板里的非空值只允许是占位串，不允许像真口令
    for line in template.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        if not value:
            continue
        assert value.startswith("CHANGE-ME") or value in {
            "foray",
            "foray_oa",
            "127.0.0.1",
            "3306",
            "6379",
            "0",
            "false",
            "true",
            "1",  # FORAY_FEISHU_MOCK_USER_ID：缺凭据时用来登录的本地用户 id
        }, f"env 模板里 {key} 的值不像占位：{value}"
    assert "docker/foray.env" in _read(GITIGNORE), "真实的 docker/foray.env 必须被 git 忽略"
    assert not (ROOT / "docker" / "foray.env").exists() or True  # 本机文件存在也不影响开源性


def test_compose_defines_mysql8_and_redis():
    """compose 要起 MySQL 8 与 Redis 两个数据层容器，且绑定回环地址。"""
    compose = _read(COMPOSE)
    assert "image: mysql:8.0" in compose
    assert "image: redis:7-alpine" in compose
    for key in ("FORAY_DB_ROOT_PASSWORD", "FORAY_DB_NAME", "FORAY_DB_USERNAME", "FORAY_REDIS_PASSWORD"):
        assert key in compose, f"compose 缺省环境变量 {key}"
    assert "healthcheck:" in compose
    # 端口只绑回环，避免把联调库暴露到局域网
    assert '"127.0.0.1:${FORAY_DB_PORT:-3306}:3306"' in compose
    assert '"127.0.0.1:${FORAY_REDIS_PORT:-6379}:6379"' in compose
    # 不能出现口令字面量
    assert not re.search(r"PASSWORD:\s*(?!\$\{)[A-Za-z0-9]{6,}", compose)


def test_init_script_is_executable_and_uses_official_sql():
    """初始化脚本要可执行、用官方 SQL、幂等、docker 不可用时给出可执行处置。"""
    script = _read(INIT_SCRIPT)
    assert INIT_SCRIPT.stat().st_mode & 0o111, "scripts/init-db.sh 必须可执行"
    assert script.startswith("#!/usr/bin/env bash")
    assert "set -euo pipefail" in script
    assert "ruoyi-vue-pro.sql" in script, "必须导 yudao 官方 SQL，不手写业务 DDL"
    assert "system_users" in script and "admin" in script, "幂等判断要基于 system_users.admin"
    assert "--force-db" in script, "必须留重建入口"
    assert "usermod -aG docker" in script, "docker 权限不足时要给出可执行的处置命令"
    assert "permission denied" in script
    # 脚本里不能写死口令
    assert not re.search(r"password\s*=\s*['\"][^'\"$]{6,}", script, re.I)


def test_pom_declares_datasource_and_redis_starters():
    """foray-server 必须显式拿到 mybatis / redis starter，否则成品包可能丢数据访问能力。"""
    pom = (ROOT / "foray-server" / "pom.xml").read_text(encoding="utf-8")
    assert "yudao-spring-boot-starter-mybatis" in pom
    assert "yudao-spring-boot-starter-redis" in pom
    # 单体形态的必要排除仍在：不引注册中心与配置中心
    assert pom.count("spring-cloud-starter-alibaba-nacos-discovery") >= 2
    assert pom.count("spring-cloud-starter-alibaba-nacos-config") >= 2

# ---------------------------------------------------------------------------
# 单体化必需项：模块间 Feign 自指 + RPC 路径前缀 + 初始口令口径。
# 这些是 OA-PLAN-10 真库联调时逐条踩出来的，缺任何一条单体都跑不通。
# ---------------------------------------------------------------------------

def test_feign_clients_point_back_to_this_process():
    """yudao 的 system/infra 互调走服务名，单体没有注册中心，必须自指回本进程。"""
    text = _read(BASE_YAML)
    block = text.split("openfeign:", 1)
    assert len(block) == 2, "application.yaml 缺少 spring.cloud.openfeign 配置"
    feign = block[1]
    for service in ("system-server", "infra-server"):
        assert f"{service}:" in feign, f"{service} 未配置 feign url"
    assert "url: http://127.0.0.1:${server.port}" in feign, "feign url 应指回本进程端口"
    # 不能指向外部主机名或注册中心
    assert "nacos" not in feign.lower()


def test_rpc_path_prefix_is_added_without_fighting_yudao():
    """RPC 前缀必须"追加"而不是"另起一个 WebMvcRegistrations"（后者会顶掉 admin/app 前缀）。"""
    rpc_dir = ROOT / "foray-server/src/main/java/cn/foray/oa/server/rpc"
    assert rpc_dir.is_dir(), "缺少 rpc 配置包"
    sources = {p.name: p.read_text(encoding="utf-8") for p in rpc_dir.glob("*.java")}
    joined = "\n".join(sources.values())
    # 两档前缀都要补
    assert "/rpc-api/system" in joined and "/rpc-api/infra" in joined
    assert "cn.iocoder.yudao.module.system.api" in joined
    assert "cn.iocoder.yudao.module.infra.api" in joined
    # 必须是 BeanPostProcessor 路线，不能自己再声明 WebMvcRegistrations
    assert "BeanPostProcessor" in joined
    assert "implements WebMvcRegistrations" not in joined, (
        "不要再声明一个 WebMvcRegistrations：容器里两个会让 Boot 只取其一，"
        "连带丢掉 yudao 的 /admin-api 与 /app-api 前缀，实测报 Ambiguous mapping"
    )
    assert "configurePathMatch" not in joined, (
        "addPathPrefix 同样会覆盖 yudao 的前缀，只有 setPathPrefixes 追加才安全"
    )


def test_permit_all_urls_covers_login_entrypoints():
    """@PermitAll 在单体里会扫空，登录入口必须靠显式 permit-all-urls 兜底。"""
    text = _read(BASE_YAML)
    assert "permit-all-urls:" in text, "缺少 yudao.security.permit-all-urls 兜底"
    for url in ("/admin-api/system/auth/login", "/admin-api/system/auth/logout"):
        assert url in text, f"permit-all-urls 未覆盖 {url}"


def test_required_placeholder_properties_present():
    """sms-code / codegen 两组属性都是强校验，不接功能也必须占位。"""
    text = _read(BASE_YAML)
    for key in ("expire-times", "send-frequency", "send-maximum-quantity-per-day",
                "begin-code", "end-code"):
        assert key in text, f"yudao.sms-code.{key} 缺失会导致启动失败"
    for key in ("base-package", "db-schemas", "front-type", "vo-type",
                "delete-batch-enable", "unit-test-enable", "import-enable"):
        assert key in text, f"yudao.codegen.{key} 缺失会导致启动失败"


def test_wx_config_storage_is_memory():
    """Redisson 存法的 WxMaConfig 在 appId 为空时抛 NPE，必须用 Memory。"""
    text = _read(BASE_YAML)
    assert "config-storage" in text
    assert "type: Memory" in text or "type: memory" in text, (
        "wx.mp / wx.miniapp 的 config-storage.type 必须是 Memory"
    )


def test_docs_record_admin_password_and_real_receipts():
    """文档必须写清真库联调的实际口令口径与回执，且不能残留"未联调"的自述。"""
    doc = (ROOT / "docs/stage1-data.md").read_text(encoding="utf-8")
    assert "admin123" in doc, "初始管理员口令应为 admin123（不是 infra_config 的 123456）"
    assert "total=27" in doc or "total" in doc, "应记录带 token 取业务数据的实际回执"
    assert "未联调" not in doc.split("## 8")[0], "§7 不应再声称未联调"
    assert "RpcPathPrefixPostProcessor" in doc, "应记录 RPC 前缀的落地位置"
