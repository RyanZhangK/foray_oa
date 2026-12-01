"""前端工程脚手架与设计系统的接入契约。

阶段 1 前端只做两件事：把设计系统四层样式接进来、把导航契约当成唯一菜单来源。
这里断言的都是「结构能撑住」，不测像素。
"""

from __future__ import annotations

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web"
STYLES = WEB / "src" / "shared" / "styles"


def test_web_project_files_exist():
    for name in ["package.json", "tsconfig.json", "vite.config.ts", "index.html"]:
        assert (WEB / name).is_file(), name
    for name in ["main.ts", "App.vue"]:
        assert (WEB / "src" / name).is_file(), name


def test_package_json_scripts_and_vue_dependency():
    pkg = json.loads((WEB / "package.json").read_text(encoding="utf-8"))
    assert pkg["name"] == "foray-oa-web"
    assert pkg.get("type") == "module"
    scripts = pkg["scripts"]
    # 构建必须先做类型检查：设计令牌写错类型不会在运行时暴露
    assert "vue-tsc --noEmit" in scripts["build"]
    assert "vite build" in scripts["build"]
    deps = pkg["dependencies"]
    assert "vue" in deps
    dev = pkg["devDependencies"]
    for name in ["vite", "vue-tsc", "typescript", "@vitejs/plugin-vue"]:
        assert name in dev, name


def test_vite_config_proxies_admin_api_to_monolith():
    config = (WEB / "vite.config.ts").read_text(encoding="utf-8")
    assert '"/admin-api"' in config
    # 单体后端默认端口，和 foray-server application.yaml 的 server.port 保持一致
    server_yaml = (
        ROOT / "foray-server" / "src" / "main" / "resources" / "application.yaml"
    ).read_text(encoding="utf-8")
    port = re.search(r"^server:\s*\n\s*port:\s*(\d+)", server_yaml, re.M)
    assert port, "application.yaml 应该声明 server.port"
    assert port.group(1) in config, f"proxy 端口应与后端一致：{port.group(1)}"


def test_entry_imports_full_style_stack_in_order():
    """四层样式必须按 tokens → base → shell → components 的顺序加载。"""
    index_css = (STYLES / "index.css").read_text(encoding="utf-8")
    order = re.findall(r"@import\s+[\"']\./([a-z]+)\.css[\"']", index_css)
    assert order == ["tokens", "base", "shell", "components"], order
    main_ts = (WEB / "src" / "main.ts").read_text(encoding="utf-8")
    assert "shared/styles/index.css" in main_ts


def test_app_mounts_to_root_div():
    main_ts = (WEB / "src" / "main.ts").read_text(encoding="utf-8")
    assert "createApp(App)" in main_ts
    assert '".mount("#app")' in main_ts or '.mount("#app")' in main_ts
    html = (WEB / "index.html").read_text(encoding="utf-8")
    assert 'id="app"' in html
    assert "/src/main.ts" in html
    assert 'lang="zh-CN"' in html


def test_navigation_comes_from_single_source():
    """菜单只能在 portal/nav.ts 定义一份，App.vue 不许另写菜单字面量。"""
    app = (WEB / "src" / "App.vue").read_text(encoding="utf-8")
    assert "from \"./portal/nav\"" in app or "from './portal/nav'" in app
    assert "NAV" in app and "navNo" in app
    # 页面名不得硬编码在 shell 里（否则新增页面要改两处）
    nav_ts = (WEB / "src" / "portal" / "nav.ts").read_text(encoding="utf-8")
    for label in ["工作台", "采购", "日程", "考勤", "设置", "管理中心"]:
        assert label in nav_ts
        assert label not in app, f"App.vue 不该硬编码菜单文案：{label}"


def test_shell_marks_current_page_and_signal_bar():
    app = (WEB / "src" / "App.vue").read_text(encoding="utf-8")
    # 当前位置靠 aria-current="page"，样式由 shell.css 的 [aria-current="page"] 接管
    assert "aria-current" in app
    assert 'class="signal-bar"' in app
    shell = (STYLES / "shell.css").read_text(encoding="utf-8")
    assert '[aria-current="page"]' in shell


def test_no_inline_styles_or_bare_hex_in_shell_component():
    """组件里不写内联样式与裸色值：所有视觉口径都收在样式层。"""
    app = (WEB / "src" / "App.vue").read_text(encoding="utf-8")
    assert "style=" not in app, "App.vue 不应出现内联 style"
    bare = re.findall(r"#[0-9a-fA-F]{3,8}\b", app)
    assert not bare, f"App.vue 出现裸色值：{bare[:5]}"