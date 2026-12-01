"""设计令牌与文件权威性测试。

对应 plan.md 第 4.2 节「前端视觉约束」与第 7 节已拍板的
「白标主题作废、改现代 Element Plus 方向」「字体用 HarmonyOS Sans、不单独迁移字体二进制」。

测试只读取源码文本，不依赖 Node / 浏览器：约束是否被守住，由 token 与服务端的约定决定，
而不是由渲染结果决定。视觉口径本此重制为：靛蓝主色 + 中性灰阶 + 圆角 + 浅阴影 + 克制动效。
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
STYLES = ROOT / "web" / "src" / "shared" / "styles"
TOKENS = STYLES / "tokens.css"
LAYERS = [STYLES / "base.css", STYLES / "shell.css", STYLES / "components.css"]
NAV = ROOT / "web" / "src" / "portal" / "nav.ts"

# nav.ts 的 interface 声明（Node 求值校验时剥离）
INTERFACE_DECL = re.compile(r"export interface [\s\S]*?\n}\n")


# 旧门户自带字体目录（plan.md 7.3：只声明 HarmonyOS Sans，不搬运旧字体二进制）
LEGACY_FONT_DIR = "/ui/fonts"
LEGACY_FONT_FAMILIES = (
    "Foray Sans",
    "Novecento Wide",
    "Space Grotesk",
    "Gilroy",
)


def _read(path: Path) -> str:
    assert path.is_file(), f"缺少交付文件：{path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def _tokens() -> dict[str, str]:
    """把 tokens.css 的 :root 声明解析成 {变量名: 值}。

    只解析 :root 块：色板只有一份，`html.dark` 已随「常驻深色」的定稿移除，
    不再存在「基准亮色 + 暗色覆盖」两套值。
    """
    text = _read(TOKENS)
    root = re.search(r":root\s*\{([^}]*)\}", text, re.DOTALL)
    body = root.group(1) if root else text
    return dict(re.findall(r"(--[a-z0-9-]+)\s*:\s*([^;]+);", body))


def _hex_to_rgb(value: str) -> tuple[int, int, int]:
    value = value.strip().lstrip("#")
    assert len(value) == 6, f"不是 6 位十六进制色值：{value}"
    return tuple(int(value[i : i + 2], 16) for i in (0, 2, 4))  # type: ignore[return-value]


def _luminance(value: str) -> float:
    def channel(raw: int) -> float:
        c = raw / 255
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    r, g, b = (channel(c) for c in _hex_to_rgb(value))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def _contrast(fg: str, bg: str) -> float:
    a, b = _luminance(fg), _luminance(bg)
    hi, lo = max(a, b), min(a, b)
    return (hi + 0.05) / (lo + 0.05)


def test_every_layer_file_exists() -> None:
    for path in [TOKENS, *LAYERS, NAV]:
        assert path.is_file(), f"缺少交付文件：{path.relative_to(ROOT)}"


def test_fonts_are_harmonyos_sans_only() -> None:
    """字体统一为 HarmonyOS Sans：所有文字族变量都指向它，且不引用旧字体文件。"""
    tokens = _tokens()
    assert "HarmonyOS Sans" in tokens.get("--f-sans", ""), "--f-sans 必须包含 HarmonyOS Sans"

    for name in ("--f-cn", "--f-wide", "--f-num", "--f-tech"):
        assert tokens.get(name, "").strip() == "var(--f-sans)", f"{name} 必须收敛到 --f-sans"

    text = _read(TOKENS)
    assert "@font-face" not in text, "不应再有 @font-face：字体由系统提供，不搬运二进制"
    assert LEGACY_FONT_DIR not in text, f"不应再引用旧字体目录 {LEGACY_FONT_DIR}"

    for family in LEGACY_FONT_FAMILIES:
        assert family not in text, f"旧字体 {family} 必须全部移除"


def test_fallback_chain_covers_cjk() -> None:
    """回落链必须覆盖中文，生僻姓名不能掉成方块。"""
    sans = _tokens()["--f-sans"]
    for fallback in ("PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "sans-serif"):
        assert fallback in sans, f"--f-sans 回落链缺少 {fallback}"


def test_modern_radius_replaces_cut_corners() -> None:
    """现代主题用圆角而非零圆角/切角。"""
    tokens = _tokens()
    assert tokens.get("--radius", "").strip() == "8px", "主题应使用 8px 圆角"

    for name in ("--radius-sm", "--radius-lg"):
        value = tokens.get(name, "").strip()
        assert value.endswith("px"), f"{name} 应是非零圆角，实际 {value!r}"

    assert not any(k.startswith("--cut") for k in tokens), "切角令牌应整体移除"
    for path in [TOKENS, *LAYERS]:
        assert "polygon(" not in _read(path), f"{path.name} 不再使用 clip-path 切角"

    # 圆角只走令牌：样式层不得散落裸 px 值
    for path in LAYERS:
        for raw in re.findall(r"border-radius:\s*([^;]+);", _read(path)):
            assert "var(--radius" in raw or raw.strip() == "50%", (
                f"{path.name} 出现裸圆角值 {raw!r}，应改走 --radius 令牌"
            )


def test_indigo_primary_replaces_acid_yellow() -> None:
    """主色仍是靛蓝；酸性黄 #FFFA00 及其令牌整体移除。"""
    tokens = _tokens()
    assert tokens.get("--c-primary", "").strip().upper() == "#5468E8", "主色填充应为靛蓝 #5468E8"
    assert tokens.get("--c-primary-text", "").strip().upper() == "#93A7FF", "文字主色应比填充亮一档"
    assert tokens.get("--c-paper", "").strip().upper() == "#0D1219", "画布应为最深底色"
    assert tokens.get("--c-ink", "").strip().upper() == "#E9EEF7", "正文应为近白中性色"

    assert "--c-yellow" not in tokens, "旧酸性黄令牌应移除"
    assert "#FFFA00" not in _read(TOKENS).upper(), "酸性黄 #FFFA00 必须整体移除"

    # 强调色角色别名（--accent）应指向主色，而不是残留的黄色
    assert tokens.get("--accent", "").strip() == "var(--c-primary)", "--accent 应指向主色"


def test_primary_splits_fill_and_text_roles() -> None:
    """深色底下主色必须拆成两个角色，否则总有一个用例是糊的。

    填充色要配白字（按钮底），文字色要在深底上读（链接、标签字）。
    同一个值同时干这两件事必翻车：填充色当文字只有 3.6:1，文字色配白字只有 2.3:1。
    """
    tokens = _tokens()
    fill = tokens["--c-primary"].strip()
    text = tokens["--c-primary-text"].strip()
    paper = tokens["--c-paper"].strip()
    surface = tokens["--c-surface"].strip()

    assert fill != text, "填充主色与文字主色不能是同一个值"

    ratio = _contrast(tokens["--c-primary-ink"].strip(), fill)
    assert ratio >= 4.5, f"填充主色 {fill} 配字只有 {ratio:.2f}:1，按钮文字会糊"

    for bg_name, bg in (("--c-paper", paper), ("--c-surface", surface)):
        ratio = _contrast(text, bg)
        assert ratio >= 4.5, f"文字主色 {text} 在 {bg_name} 上只有 {ratio:.2f}:1"


def test_card_lifts_above_canvas_in_dark_palette() -> None:
    """画布最深、卡片抬一档：深色底上卡片若比画布更暗，会读成「凹进去」。"""
    tokens = _tokens()
    paper = tokens["--c-paper"].strip()
    card = tokens["--c-white"].strip()
    surface = tokens["--c-surface"].strip()

    assert _luminance(card) > _luminance(paper), "卡片亮度必须高于画布"
    assert _luminance(surface) > _luminance(card), "次级面亮度必须高于卡片"
    assert _contrast(card, paper) >= 1.12, "卡片与画布的可感知差异太小，结构会糊成一片"


def test_text_contrast_meets_wcag_aa() -> None:
    tokens = _tokens()
    paper = tokens["--c-paper"].strip()
    surface = tokens["--c-surface"].strip()

    # 正文/次级/元信息文字：在纸白与次级面板底上都要 ≥ 4.5:1
    for name in ("--c-ink", "--c-text-2", "--c-text-3"):
        for bg_name, bg in (("--c-paper", paper), ("--c-surface", surface)):
            ratio = _contrast(tokens[name].strip(), bg)
            assert ratio >= 4.5, f"{name} 在 {bg_name} 上只有 {ratio:.2f}:1，低于 4.5:1"

    # 语义色承载状态文字，同样按正文标准
    for name in ("--c-ok", "--c-warn", "--c-danger"):
        ratio = _contrast(tokens[name].strip(), paper)
        assert ratio >= 4.5, f"{name} 在纸白上只有 {ratio:.2f}:1"


def test_signal_bar_uses_indigo_violet_gradient() -> None:
    """信号条：顶部 3px，靛蓝 → 紫罗兰渐变，不再用旧的洋红/黄/薄荷三色。"""
    tokens = _tokens()
    assert tokens["--bar-h"].strip() == "3px"
    base = _read(STYLES / "base.css")
    block = re.search(r"\.signal-bar \{[^}]*\}", base)
    assert block, "缺少 .signal-bar"
    css = block.group(0)
    assert "var(--bar-h)" in css
    gradient = re.search(r"linear-gradient\([^;]*\)", css)
    assert gradient, "信号条必须是渐变条"
    for color in ("--c-signal-a", "--c-signal-b"):
        assert color in tokens, f"tokens.css 缺少 {color}"
        assert f"var({color})" in gradient.group(0), f"信号条渐变缺少 var({color})"
    assert "border-left" not in css and "border-bottom" not in css


def test_cards_lift_with_shadow_not_shift() -> None:
    """现代 hover 用浅阴影抬起卡片，不再向右位移、也不再落下墨色竖条。"""
    tokens = _tokens()
    assert "--hover-shift" not in tokens, "旧位移 hover 令牌应移除"
    assert "--shadow-md" in tokens, "缺少悬停阴影令牌"
    assert "--shadow-lg" in tokens, "缺少悬浮阴影令牌"

    comp = _read(STYLES / "components.css")
    hover = re.search(r"\.card\.liftable:hover[^{]*\{[^}]*\}", comp)
    assert hover, "缺少卡片悬停抬起样式"
    assert "box-shadow" in hover.group(0), "悬停应通过阴影表达"
    assert "var(--shadow" in hover.group(0), "悬停阴影必须走令牌"
    assert "translateX" not in hover.group(0), "悬停不应再平移内容"


def test_animations_are_restrained_and_finite() -> None:
    """克制动效：允许透明度渐隐与位移过渡，但不跑无限循环动画。"""
    for path in LAYERS:
        text = _read(path)
        assert "animation-iteration-count: infinite" not in text, f"{path.name} 不允许无限循环动画"
        assert re.search(r"animation:[^;]*\binfinite\b", text) is None, f"{path.name} 不允许无限循环动画"

    comp = _read(STYLES / "components.css")
    assert "transition" in comp, "应具备过渡动效"
    assert "var(--t-" in comp, "动效时长应走令牌"


def test_accessibility_primitives_present() -> None:
    base = _read(STYLES / "base.css")
    assert ".sr-only" in base, "缺少视觉隐藏类"
    assert ":focus-visible" in base, "缺少键盘焦点样式"

    for path in [TOKENS, *LAYERS]:
        assert "prefers-reduced-motion" in _read(path), f"{path.name} 缺少减少动态效果适配"

    ms = re.search(r"@media \(prefers-reduced-motion: reduce\) \{\s*:root \{(?P<body>[^}]*)\}", _read(TOKENS))
    assert ms, "tokens.css 必须把动效时长在减少动态效果时归零"
    for name in ("--t-fast", "--t-base", "--t-slow", "--t-entrance", "--t-nav"):
        assert re.search(rf"{name}:\s*0s", ms.group("body")), f"减少动态效果时 {name} 必须为 0s"


def test_mobile_touch_targets_and_input_font() -> None:
    tokens = _tokens()
    assert tokens["--tap-min"].strip() == "44px", "手机端点击区不得小于 44px"
    assert tokens["--touch-font"].strip() == "16px", "手机端输入字号 16px，防止 iOS 聚焦缩放"

    comp = _read(STYLES / "components.css")
    assert "@media (max-width: 900px)" in comp, "组件层手机断点要与外壳统一在 900px"
    assert "var(--touch-font)" in comp


def test_unknown_colors_stay_in_tokens() -> None:
    """样式层不写裸色值：所有颜色都来自 tokens.css 变量。"""
    tokens = _tokens()
    known = {v.strip().lower() for v in tokens.values()}
    for path in LAYERS:
        for raw in re.findall(r"#[0-9a-fA-F]{3,8}\b", _read(path)):
            assert raw.lower() in known, f"{path.name} 出现裸色值 {raw}，应改为 tokens 变量"


def test_nav_contract_matches_plan_scope() -> None:
    text = _read(NAV)

    # 2026-12 改版：侧栏收敛为「成员侧五页 + 仅授权可见的管理中心」两组
    for group in ("WORKSPACE", "ADMIN"):
        assert group in text, f"导航缺少 {group} 分组"

    # plan.md 第 9 节排除项：MCP 端点不建，导航不得出现 MCP 入口
    assert "mcp" not in text.lower(), "导航不得包含 MCP 接入页"

    assert "export function navNo" in text
    numbers = sorted(re.findall(r'no:\s*"(\d{2})"', text))
    assert numbers == sorted({f"{i:02d}" for i in range(1, len(numbers) + 1)}), (
        f"导航编号必须从 01 连续且唯一，实际为 {numbers}"
    )





def _strip_ts_types(source: str) -> str:
    """剥掉 nav.ts 的 TypeScript 类型标注，得到 Node 可直接求值的 ESM。

    只处理本文件实际用到的子集：interface 声明、NavGroup[] 标注、函数参数类型与返回类型。
    故意不追求通用性——它只用于测试里的运行期契约校验。
    """
    out = INTERFACE_DECL.sub("", source)
    out = re.sub(r":\s*NavGroup\[\]", "", out)
    # 2026-12 改版新增了 DRILL_ROUTES / REDIRECTS 两处类型标注，同样剥掉
    out = re.sub(r":\s*(?:string|number|boolean)\[\]", "", out)
    out = re.sub(r":\s*Record<[^>]+>", "", out)
    out = re.sub(
        r"\(([\w ]*?):\s*(?:string|number|boolean|Nav\w+(?:\s*\|\s*undefined)?)"
        r"(?:\s*\|\s*\w+)*\)",
        r"(\1)",
        out,
    )
    out = re.sub(r":\s*(?:string|NavItem(?:\s*\|\s*undefined)?)(?=\s*\{)", "", out)
    return out


def _run_nav_with_node() -> dict[str, object]:
    """用 Node 直接求值 nav.ts（剥掉类型标注后作为 ESM 执行），验证运行期契约。"""
    node = shutil.which("node")
    if node is None:
        pytest.skip("本机没有 node，跳过运行期契约校验")

    source = _read(NAV)
    js = _strip_ts_types(source)
    probe_js = f"""
const src = {json.dumps(js)};
const mod = await import('data:text/javascript;base64,' + Buffer.from(src).toString('base64'));
const flat = mod.NAV.flatMap((g) => g.items);
console.log(JSON.stringify({{
  groups: mod.NAV.map((g) => g.label),
  nos: flat.map((i) => i.no),
  hrefs: flat.map((i) => i.href),
  homed: mod.navNo('/'),
  attendance: mod.navNo('/attendance'),
  unknown: mod.navNo('/nope'),
}}));
"""
    done = subprocess.run(  # noqa: S603 - 固定解释器与固定脚本，无用户输入
        [node, "--input-type=module", "-e", probe_js],
        capture_output=True,
        text=True,
        timeout=60,
        check=False,
    )
    assert done.returncode == 0, f"node 求值 nav.ts 失败：{done.stderr.strip()}"
    return json.loads(done.stdout)


def test_nav_runtime_contract() -> None:
    """nav.ts 必须能被 Node 直接 import：三段式、连续编号、navNo 命中与未命中语义。"""
    probe = _run_nav_with_node()
    assert probe["groups"] == ["WORKSPACE", "ADMIN"]
    assert probe["nos"] == [f"{i:02d}" for i in range(1, len(probe["nos"]) + 1)], probe["nos"]
    assert len(set(probe["hrefs"])) == len(probe["hrefs"]), "导航路径不得重复"
    assert probe["attendance"] == "04"
    assert probe["homed"] == "01"
    assert probe["unknown"] == "", "未命中必须返回空串（页头据此隐藏页码）"