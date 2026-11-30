"""Element Plus 主题桥：把现代设计系统的令牌映射到组件库。

这一层的风险是「漂移」：一旦有人在页面里直接写内联样式或自己覆盖
--el-color-primary，视觉口径就在团队里悄悄分叉。所以这里断言：
1. 主题层存在且排在样式入口的最后（Element 官方 :root 之后才能覆盖）；
2. 主色为靛蓝、语义色各自独立、圆角非零且全部走 tokens 变量，无裸色值；
3. 示范页只用 Element 组件与设计系统类名，不内联样式、不自造颜色。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web"
STYLES = WEB / "src/shared/styles"
ELEMENT_CSS = STYLES / "element/index.css"
INDEX_CSS = STYLES / "index.css"
THEME_TS = WEB / "src/shared/element/theme.ts"
MEMBER_PAGE = WEB / "src/portal/pages/MemberPage.vue"
MAIN_TS = WEB / "src/main.ts"
PACKAGE_JSON = WEB / "package.json"


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_element_theme_layer_is_last_in_cascade() -> None:
    """element 层必须是第五层：排在 shell/components 之后，否则被官方样式盖回去。"""
    index = _text(INDEX_CSS)
    imports = re.findall(r'@import\s+"\./([^"]+)"', index)
    assert imports[-1] == "element/index.css", f"样式入口顺序不对：{imports}"
    assert imports[:4] == ["tokens.css", "base.css", "shell.css", "components.css"]


def test_rounded_corners_use_tokens() -> None:
    """现代主题圆角非零，且四个圆角变量全部映射到 tokens 令牌。"""
    css = _text(ELEMENT_CSS)
    expected = {
        "--el-border-radius-base": "var(--radius)",
        "--el-border-radius-small": "var(--radius-sm)",
        "--el-border-radius-round": "var(--radius-pill)",
        "--el-border-radius-circle": "50%",
    }
    for name, token in expected.items():
        match = re.search(rf"{name}:\s*([^;]+);", css)
        assert match, f"缺少 {name} 覆盖"
        value = match.group(1).strip()
        assert value == token, f"{name} 应为 {token}，实际 {value}"
        assert value != "0", f"{name} 不应为零圆角"


def test_indigo_primary_not_acid_yellow() -> None:
    """主色只能是 tokens 里的靛蓝；语义色各自独立，不得用黄色冒充。"""
    css = _text(ELEMENT_CSS)
    primary = re.search(r"--el-color-primary:\s*([^;]+);", css)
    assert primary and primary.group(1).strip() == "var(--c-primary)"

    expected = {
        "success": "var(--c-ok)",
        "warning": "var(--c-warn)",
        "danger": "var(--c-danger)",
        "info": "var(--c-info)",
    }
    for semantic, token in expected.items():
        match = re.search(rf"--el-color-{semantic}:\s*([^;]+);", css)
        assert match, f"缺少语义色 --el-color-{semantic}"
        value = match.group(1).strip()
        assert value == token, f"--el-color-{semantic} 应为 {token}，实际 {value}"
        assert "yellow" not in value, f"--el-color-{semantic} 不允许用黄色：{value}"

    assert "yellow" not in css.lower(), "主题层不得再出现黄色"


def test_theme_uses_tokens_not_raw_colours() -> None:
    """主题层不得出现裸十六进制色值 —— 色板只能有一个来源（tokens.css）。"""
    css = _text(ELEMENT_CSS)
    raw = re.findall(r"#[0-9a-fA-F]{3,8}\b", css)
    assert not raw, f"element/index.css 出现裸色值：{raw[:5]}"
    assert "var(--c-" in css


def test_mobile_touch_targets_are_applied() -> None:
    """移动端：输入字号不小于 16px（否则 iOS 聚焦缩放），点击区不小于 44px。"""
    css = _text(ELEMENT_CSS)
    media = re.search(r"@media\s*\(max-width:\s*900px\)\s*\{(.+)\}\s*$", css, re.S)
    assert media, "缺少移动端断点"
    block = media.group(1)
    assert "var(--touch-font)" in block
    assert "var(--tap-min)" in block


def test_theme_module_is_single_entry() -> None:
    """Element 的注册与接口前缀都收在 theme.ts，main.ts 只调用一次。"""
    theme = _text(THEME_TS)
    assert "export function setupElementPlus" in theme
    assert 'FORAY_API_BASE = "/admin-api/foray"' in theme
    assert "element-plus/dist/index.css" in theme, "必须显式引入 Element 官方样式（在主题层之前）"

    main = _text(MAIN_TS)
    assert "setupElementPlus" in main
    assert "element-plus" not in main.replace("setupElementPlus", ""), (
        "main.ts 不应直接 import element-plus，统一走 setupElementPlus"
    )


def test_element_plus_is_a_declared_dependency() -> None:
    """依赖必须进 package.json，否则 CI 装不上（node_modules 不入库）。"""
    package = _text(PACKAGE_JSON)
    assert '"element-plus"' in package, "package.json 缺 element-plus 依赖"


def test_demo_page_follows_design_system() -> None:
    """示范页只用 Element 组件与设计系统类名：不内联样式、不写裸色值。"""
    page = _text(MEMBER_PAGE)
    assert "el-table" in page and "el-tag" in page and "el-button" in page, "示范页应展示 Element 组件"
    assert "forayFetch" in page, "示范页应走统一的 forayFetch 而不是裸 fetch"
    assert "style=" not in page, "示范页不得内联样式（会绕过主题层）"
    raw = re.findall(r"#[0-9a-fA-F]{3,8}\b", page)
    assert not raw, f"示范页出现裸色值：{raw[:5]}"


def test_demo_page_is_wired_into_the_app() -> None:
    """白标主题要有可看的落点：App.vue 必须挂载示范页，否则主题层无人验证。"""
    app_vue = _text(WEB / "src/App.vue")
    assert "MemberPage" in app_vue, "App.vue 未挂载示范页"
    assert 'import MemberPage from "./portal/pages/MemberPage.vue"' in app_vue