"""阶段 1 骨架的结构与模块边界契约。

这些断言都对应 plan.md 里的硬约束，改代码时如果越界，这里会先红：
- 3.1 模块化单体：不起微服务、不引注册中心 / 配置中心
- 3.3 复用 yudao 的 system / infra（bpm 留到阶段 2）
- 自建三个模块互不依赖业务包，只由 foray-server 聚合
- JDK 21 / Spring Boot 3 目标
"""

from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

FORAY_MODULES = ["foray-module-core", "foray-module-attendance", "foray-module-procurement"]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def _pom(module: str) -> ET.Element:
    return ET.parse(ROOT / module / "pom.xml").getroot()


def _text(el, path: str) -> str:
    node = el.find(path, NS)
    return (node.text or "").strip() if node is not None else ""


def _deps(pom: ET.Element) -> list[tuple[str, str, str]]:
    """返回 (groupId, artifactId, version) 三元组；version 可能为空（由 BOM 管理）。"""
    out = []
    for dep in pom.findall("m:dependencies/m:dependency", NS):
        out.append(
            (
                _text(dep, "m:groupId"),
                _text(dep, "m:artifactId"),
                _text(dep, "m:version"),
            )
        )
    return out


def test_root_pom_declares_four_modules():
    pom = ET.parse(ROOT / "pom.xml").getroot()
    modules = [(m.text or "").strip() for m in pom.findall("m:modules/m:module", NS)]
    assert modules == FORAY_MODULES + ["foray-server"], modules
    assert _text(pom, "m:packaging") == "pom"


def test_root_pom_targets_jdk21_and_boot3():
    pom = ET.parse(ROOT / "pom.xml").getroot()
    props = pom.find("m:properties", NS)
    assert props is not None
    java_version = _text(props, "m:java.version")
    assert java_version == "21", java_version
    # release 允许继承 java.version（Maven 会做属性替换），但不能写死别的值
    release = _text(props, "m:maven.compiler.release")
    assert release in {"21", "${java.version}"}, release
    boot_version = _text(props, "m:spring.boot.version")
    assert boot_version.startswith("3."), boot_version


def test_root_pom_imports_yudao_bom():
    pom = ET.parse(ROOT / "pom.xml").getroot()
    imported = [
        (_text(d, "m:groupId"), _text(d, "m:artifactId"), _text(d, "m:scope"))
        for d in pom.findall("m:dependencyManagement/m:dependencies/m:dependency", NS)
    ]
    assert ("cn.iocoder.cloud", "yudao-dependencies", "import") in imported, imported


def test_foray_modules_do_not_depend_on_each_other():
    """模块边界硬约束：三个自建模块之间没有任何依赖，也不依赖 foray-server。"""
    for module in FORAY_MODULES:
        deps = {artifact for _, artifact, _ in _deps(_pom(module))}
        forbidden = (set(FORAY_MODULES) - {module}) | {"foray-server"}
        overlap = deps & forbidden
        assert not overlap, f"{module} 不该依赖 {sorted(overlap)}"


def test_foray_modules_build_on_yudao_common():
    for module in FORAY_MODULES:
        deps = {artifact for _, artifact, _ in _deps(_pom(module))}
        assert "yudao-common" in deps, f"{module} 应复用 yudao-common：{sorted(deps)}"


def test_foray_server_aggregates_modules_and_reuses_yudao():
    pom = _pom("foray-server")
    deps = {artifact for _, artifact, _ in _deps(pom)}
    # 聚合自建模块
    for module in FORAY_MODULES:
        assert module in deps
    # 复用 yudao 的 system / infra
    assert "yudao-module-system-server" in deps
    assert "yudao-module-infra-server" in deps
    # 阶段 2 起引 bpm：事项验收（foray_task_accept）与采购批复（foray_procure_approve）
    # 都要走流程实例，审批结论由流程结束后回写业务列
    assert "yudao-module-bpm-server" in deps


def test_foray_server_excludes_nacos_registry_and_config():
    """plan.md 3.1：单体不引注册中心 / 配置中心。"""
    pom_text = (ROOT / "foray-server" / "pom.xml").read_text(encoding="utf-8")
    assert "spring-cloud-starter-alibaba-nacos-discovery" in pom_text
    assert "spring-cloud-starter-alibaba-nacos-config" in pom_text
    # 两个 yudao 模块依赖都各自带排除项（不能只在其中一个上加）
    pom = _pom("foray-server")
    for dep in pom.findall("m:dependencies/m:dependency", NS):
        artifact = _text(dep, "m:artifactId")
        if artifact not in {"yudao-module-system-server", "yudao-module-infra-server"}:
            continue
        excluded = {
            _text(e, "m:artifactId") for e in dep.findall("m:exclusions/m:exclusion", NS)
        }
        assert "spring-cloud-starter-alibaba-nacos-discovery" in excluded, artifact
        assert "spring-cloud-starter-alibaba-nacos-config" in excluded, artifact


def test_no_microservice_gateway_module():
    """硬约束：不做微服务拆分，因此不能出现 gateway 模块。"""
    pom = ET.parse(ROOT / "pom.xml").getroot()
    modules = [(m.text or "").strip() for m in pom.findall("m:modules/m:module", NS)]
    assert not any("gateway" in m for m in modules), modules
    assert not (ROOT / "foray-gateway").exists()


def test_application_scan_roots_cover_foray_and_yudao_packages():
    app = (
        ROOT
        / "foray-server"
        / "src"
        / "main"
        / "java"
        / "cn"
        / "foray"
        / "oa"
        / "server"
        / "ForayServerApplication.java"
    )
    source = app.read_text(encoding="utf-8")
    assert "@SpringBootApplication" in source
    match = re.search(r"scanBasePackages\s*=\s*\{(.*?)\}", source, re.S)
    assert match, "启动类应显式声明 scanBasePackages"
    packages = re.findall(r'"([^"]+)"', match.group(1))
    assert "cn.foray.oa.server" in packages
    assert "cn.foray.oa.module" in packages
    assert "cn.iocoder.yudao.module" in packages


def test_application_yaml_points_base_package_at_official_root():
    """yudao.info.base-package 必须是官方包根，写成本项目包会让 yudao 自动配置找不到类。"""
    yaml_text = (ROOT / "foray-server" / "src" / "main" / "resources" / "application.yaml").read_text(
        encoding="utf-8"
    )
    assert "base-package: cn.iocoder.yudao" in yaml_text
    assert "base-package: cn.foray.oa" not in yaml_text


def test_local_profile_keeps_no_autoconfigure_blacklist():
    """阶段 1 数据接线后，local 档不再靠 autoconfigure 黑名单摘掉 Redis / 定时任务 / 多租户。

    骨架期那条黑名单让整条数据链路都是死的（登录取不到 token、租户拦截器不生效），
    本轮已按需求清除；这里把它钉死，防止有人图省事再把 exclude 加回来。
    """
    local = (ROOT / "foray-server" / "src" / "main" / "resources" / "application-local.yaml").read_text(
        encoding="utf-8"
    )
    base = (ROOT / "foray-server" / "src" / "main" / "resources" / "application.yaml").read_text(
        encoding="utf-8"
    )
    assert "autoconfigure:" not in local
    assert "autoconfigure:" not in base
    # 数据源形状仍由 application.yaml 提供（dynamic-datasource 需要 dynamic.datasource.master 这一层）
    assert "dynamic:" in base and "master:" in base
    assert "FORAY_DB_PASSWORD" in base, "口令必须走环境变量占位，不能硬编码"


def test_wx_client_config_has_no_real_credentials():
    """wx 客户端配置是为了让 WxMpService 能实例化，仓库里绝不能出现真实 appId / secret。"""
    base = (ROOT / "foray-server" / "src" / "main" / "resources" / "application.yaml").read_text(
        encoding="utf-8"
    )
    local = (ROOT / "foray-server" / "src" / "main" / "resources" / "application-local.yaml").read_text(
        encoding="utf-8"
    )
    assert "foray-skeleton-placeholder" not in base + local
    assert "FORAY_WX_MP_APP_ID" in base
    assert not re.search(r"wx[0-9a-f]{16}", base + local), "仓库内不能出现真实微信 appId"
