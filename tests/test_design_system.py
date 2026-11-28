"""设计令牌与文件权威性测试。

对应 plan.md 第 4.2 节「前端视觉约束（硬约束，不可妥协）」与第 7 节已拍板的
「字体用 HarmonyOS Sans、不单独迁移字体二进制」。

测试只读取源码文本，不依赖 Node / 浏览器：约束是否被守住，由 token 与服务端的约定决定，
而不是由渲染结果决定。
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
    """把 tokens.css 的 :root 声明解析成 {变量名: 值}（后者覆盖前者）。"""
    text = _read(TOKENS)
    return dict(re.findall(r"(--[a-z0-9-]+)\s*:\s*([^;]+);", text))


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


def test_zero_radius_and_cut_corners() -> None:
    tokens = _tokens()
    assert tokens.get("--radius", "").strip() == "0", "全站必须零圆角"

    for name in ("--cut-sm", "--cut", "--cut-btn"):
        assert "polygon(" in tokens.get(name, ""), f"{name} 必须是 polygon 切角"

    for path in [TOKENS, *LAYERS]:
        text = _read(path)
        assert "border-radius" not in text, f"{path.name} 出现 border-radius，破坏零圆角约束"
        assert "borderRadius" not in text


def test_single_accent_color() -> None:
    tokens = _tokens()
    assert tokens["--c-yellow"].strip().upper() == "#FFFA00"
    assert tokens["--c-ink"].strip().upper() == "#191919"
    assert tokens["--c-paper"].strip().upper() == "#FAFAFA"

    # 强调色只有一种：不允许再出现第二种高饱和黄
    yellows = {v.strip().upper() for k, v in tokens.items() if v.strip().upper().startswith("#FF")}
    distinct_yellow = {y for y in yellows if _is_yellowish(y)}
    assert distinct_yellow <= {"#FFFA00", "#EFE701", "#FFFBCC"}, f"强调色出现额外变体：{distinct_yellow}"


def _is_yellowish(value: str) -> bool:
    r, g, b = _hex_to_rgb(value)
    return r > 0xE0 and g > 0xE0 and b < 0x80


def test_accent_is_not_used_for_progress_fill() -> None:
    """审计 P2-3：黄色对纸底 1.05:1，不能做进度填充。"""
    text = _read(STYLES / "components.css")
    progress_block = re.search(r"\.progress > i \{[^}]*\}", text)
    assert progress_block, "缺少进度条填充样式"
    assert "--c-yellow" not in progress_block.group(0), "进度填充不得使用强调黄"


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


def test_signal_bar_is_three_pixels_and_top_only() -> None:
    tokens = _tokens()
    assert tokens["--bar-h"].strip() == "3px"
    base = _read(STYLES / "base.css")
    block = re.search(r"\.signal-bar \{[^}]*\}", base)
    assert block, "缺少 .signal-bar"
    css = block.group(0)
    assert "var(--bar-h)" in css
    gradient = re.search(r"linear-gradient\([^;]*\)", block.group(0))
    assert gradient, "信号条必须是渐变三色条"
    # 渐变只允许引用变量（颜色值本身由 tokens 提供，样式层不写裸色值）
    for color in ("--c-magenta", "--c-yellow", "--c-mint"):
        assert color in tokens, f"tokens.css 缺少 {color}"
        assert f"var({color})" in gradient.group(0), f"信号条渐变缺少 var({color})"
    # 只允许顶部一条：不得出现左右竖条或底部条
    assert "border-left" not in css and "border-bottom" not in css


def test_hover_shifts_content_and_drops_ink_bar() -> None:
    comp = _read(STYLES / "components.css")
    assert "var(--hover-shift)" in comp, "行悬停必须使用 --hover-shift"
    tokens = _tokens()
    assert tokens["--hover-shift"].strip() == "6px"
    block = re.search(r"\.sched-row:hover[^{]*\{[^}]*\}", comp)
    assert block and "translateX(var(--hover-shift))" in block.group(0)


def test_entrance_animation_has_no_opacity_fade() -> None:
    """入场纯位移/纯几何：任何 opacity 0 → 1 的入场都禁止（会闪）。"""
    base = _read(STYLES / "base.css")
    enter = re.search(r"@keyframes moduleEnter \{[^}]*\}[^}]*\}", base)
    assert enter, "缺少 moduleEnter"
    assert "opacity" not in enter.group(0), "入场动画不得使用 opacity"

    for path in LAYERS:
        text = _read(path)
        assert "animation-iteration-count: infinite" not in text, f"{path.name} 不允许无限循环动画"
        assert re.search(r"animation:[^;]*\binfinite\b", text) is None, f"{path.name} 不允许无限循环动画"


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

    for group in ("MANAGEMENT", "PERSONAL", "DIAGNOSTICS"):
        assert group in text, f"导航缺少 {group} 分组"

    # plan.md 第 9 节排除项：MCP 端点不建，导航不得出现 MCP 入口
    assert "mcp" not in text.lower(), "导航不得包含 MCP 接入页"

    assert "export function navNo" in text
    numbers = sorted(re.findall(r'no:\s*"(\d{2})"', text))
    assert numbers == sorted({f"{i:02d}" for i in range(1, len(numbers) + 1)}), (
        f"导航编号必须从 01 连续且唯一，实际为 {numbers}"
    )


def test_design_doc_records_font_decision() -> None:
    """字体改为 HarmonyOS Sans 是已拍板决定，必须随资产一起记录（plan.md 的修订属另一任务）。"""
    doc = _read(ROOT / "docs" / "design-system.md")
    assert "HarmonyOS Sans" in doc, "设计系统交付说明需记录字体拍板结果"
    assert "不提交" in doc or "不迁移" in doc, "需说明不搬运字体二进制"


def _strip_ts_types(source: str) -> str:
    """剥掉 nav.ts 的 TypeScript 类型标注，得到 Node 可直接求值的 ESM。

    只处理本文件实际用到的子集：interface 声明、NavGroup[] 标注、函数参数类型与返回类型。
    故意不追求通用性——它只用于测试里的运行期契约校验。
    """
    out = INTERFACE_DECL.sub("", source)
    out = re.sub(r":\s*NavGroup\[\]", "", out)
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
    assert probe["groups"] == ["MANAGEMENT", "PERSONAL", "DIAGNOSTICS"]
    assert probe["nos"] == [f"{i:02d}" for i in range(1, len(probe["nos"]) + 1)], probe["nos"]
    assert len(set(probe["hrefs"])) == len(probe["hrefs"]), "导航路径不得重复"
    assert probe["attendance"] == "02"
    assert probe["homed"] == "07"
    assert probe["unknown"] == "", "未命中必须返回空串（页头据此隐藏页码）"