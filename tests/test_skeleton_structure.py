"""阶段 1 骨架的目录形态断言。

与 tests/test_skeleton_contract.py 的分工：
- 本文件只看「东西在不在、路径对不对」，不解析 pom 内容；
- 契约层（依赖方向、exclusion、扫描包、配置来源）在 test_skeleton_contract.py 里断言。
"""

from __future__ import annotations

from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent

FORAY_MODULES = ("core", "attendance", "procurement")


def _read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


@pytest.mark.parametrize("module", FORAY_MODULES)
def test_module_layout(module: str) -> None:
    """三个自建模块都必须有 pom 与 package-info，且包路径落在 cn/foray/oa/module/<module>。"""
    base = ROOT / f"foray-module-{module}"
    assert (base / "pom.xml").is_file(), f"{base.name}/pom.xml 缺失"
    pkg = base / "src/main/java/cn/foray/oa/module" / module / "package-info.java"
    assert pkg.is_file(), f"{base.name} 的 package-info.java 缺失：{pkg}"


def test_module_package_info_declares_boundary() -> None:
    """模块边界是硬约束，package-info 里必须把边界写清楚，而不是留空包。"""
    for module in FORAY_MODULES:
        text = _read(f"foray-module-{module}/src/main/java/cn/foray/oa/module/{module}/package-info.java")
        assert f"package cn.foray.oa.module.{module};" in text
        assert "边界" in text, f"foray-module-{module} 的 package-info 未写明模块边界"


def test_server_entrypoint_layout() -> None:
    """启动模块必须有主类与两份配置档：base 档放公共配置，local 档放本机临时开关。"""
    assert (ROOT / "foray-server/src/main/java/cn/foray/oa/server/ForayServerApplication.java").is_file()
    resources = ROOT / "foray-server/src/main/resources"
    assert (resources / "application.yaml").is_file()
    assert (resources / "application-local.yaml").is_file()


def test_no_gateway_or_microservice_module() -> None:
    """模块化单体是硬约束：仓库根不得出现网关或独立微服务模块目录。"""
    for banned in ("foray-gateway", "foray-module-bpm", "foray-ui"):
        assert not (ROOT / banned).exists(), f"不应出现 {banned}（plan.md 排除项 / 阶段 2 之后再说）"


def test_frontend_files_exist() -> None:
    """前端脚手架与设计系统必须同时在位：脚手架引用样式，样式来自 OA-PLAN-5。"""
    for rel in (
        "web/package.json",
        "web/tsconfig.json",
        "web/vite.config.ts",
        "web/index.html",
        "web/src/main.ts",
        "web/src/App.vue",
        "web/src/portal/nav.ts",
        "web/src/shared/styles/index.css",
        "web/src/shared/styles/tokens.css",
        "web/src/shared/styles/base.css",
        "web/src/shared/styles/shell.css",
        "web/src/shared/styles/components.css",
    ):
        assert (ROOT / rel).is_file(), f"{rel} 缺失"


def test_reference_checkout_is_ignored() -> None:
    """官方仓库克隆放在 .ref/ 里做只读对标，不能进版本库。

    判断依据只能是根 .gitignore 里的 `.ref/` 规则——`.ref/` 整个目录不入库，
    CI 检出后根本没有 `.ref/.gitignore` 这个文件，读它必崩。
    """
    assert ".ref/" in _read(".gitignore")