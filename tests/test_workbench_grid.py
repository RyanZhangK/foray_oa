"""工作台格栅的契约：档位、跨列、持久化版本与响应式降级。

这些断言都对着源码里真实存在的字符串，不校验渲染结果——渲染由截图核验，
这里只保证「档位机制没被悄悄改回等宽方砖」。
"""
from __future__ import annotations

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKBENCH = ROOT / "web" / "src" / "shared" / "ui" / "workbench"
CARDS = WORKBENCH / "cards.ts"
LAYOUT = WORKBENCH / "layout.ts"
TYPES = WORKBENCH / "types.ts"
CSS = WORKBENCH / "workbench.css"
PAGE = ROOT / "web" / "src" / "portal" / "pages" / "WorkbenchPage.vue"
DRAWER = WORKBENCH / "CardManagerDrawer.vue"
DOC = ROOT / "docs" / "frontend-revamp" / "05-deliverables.md"


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def test_grid_is_twelve_columns_with_four_spans() -> None:
    css = _read(CSS)
    # 只取第一个断点之前的基础样式：后面 @media 里的同名选择器是覆盖值，不是基准。
    base = css.split("@media")[0]
    assert "grid-template-columns: repeat(12, minmax(0, 1fr))" in base, "桌面栅格不是 12 列"
    spans = dict(re.findall(r"\.wb-slot\.size-(\w+) \{\s*grid-column: span (\d+);", base))
    assert spans == {"sm": "4", "md": "6", "lg": "8", "xl": "12"}, spans


def test_mobile_collapses_every_size_to_one_column() -> None:
    css = _read(CSS)
    mobile = css.split("@media (max-width: 900px)")[1]
    block = mobile.split("@media")[0]
    for size in ("size-sm", "size-md", "size-lg", "size-xl"):
        assert f".wb-slot.{size}" in block, f"手机断点没有覆盖 {size}"
    assert "grid-column: span 1;" in block


def test_every_card_declares_a_known_size() -> None:
    cards = _read(CARDS)
    sizes = re.findall(r'\n  \{\n    id: "(W\d\d)",', cards)
    assert len(sizes) == 13, f"卡片数量不对：{len(sizes)}"
    declared = dict(re.findall(r'id: "(W\d\d)",(?:.|\n)*?size: "(\w+)"', cards))
    assert len(declared) == 13, declared
    assert set(declared.values()) <= {"sm", "md", "lg", "xl"}, declared
    # 通栏只有团队概览这一张：它是唯一「跨全组汇总」的卡。
    xl = [card for card, size in declared.items() if size == "xl"]
    assert xl == ["W12"], xl


def test_types_export_span_rows_and_labels() -> None:
    types = _read(TYPES)
    assert re.search(r"SIZE_SPAN: Record<CardSize, number> = \{ sm: 4, md: 6, lg: 8, xl: 12 \}", types)
    rows = re.search(r"SIZE_ROWS: Record<CardSize, number> = \{ sm: (\d+), md: (\d+), lg: (\d+), xl: (\d+) \}", types)
    assert rows, "SIZE_ROWS 缺失"
    numbers = [int(value) for value in rows.groups()]
    assert numbers == sorted(numbers) and len(set(numbers)) == 4, f"行数必须随档位单调递增：{numbers}"
    assert "isCardSize" in types and "SIZE_TEXT" in types


def test_layout_version_moves_to_two_and_keeps_size() -> None:
    layout = _read(LAYOUT)
    assert "const LAYOUT_VERSION = 2;" in layout
    assert "cards: entries.map((entry) => ({ id: entry.id, visible: entry.visible, size: entry.size }))" in layout
    # 旧布局（没有 size）要回落到卡片默认值，而不是整份丢弃。
    assert "function sizeOf(id: string, raw: unknown): CardSize {" in layout
    assert 'return CARD_MAP[id]?.size ?? "md";' in layout
    assert "size: sizeOf(id, size)" in layout


def test_page_passes_size_class_and_persists_changes() -> None:
    page = _read(PAGE)
    assert "`size-${entry.size}`" in page, "槽位没有带档位类"
    assert "function setCardSize(id: string, size: CardSize): void {" in page
    assert "void persist();" in page.split("function setCardSize")[1].split("function ")[0]
    assert '@size="setCardSize"' in page, "抽屉的档位事件没有接上"


def test_drawer_size_buttons_are_keyboard_reachable() -> None:
    drawer = _read(DRAWER)
    assert 'v-for="size in CARD_SIZES"' in drawer
    assert ':aria-pressed="sizeOf(card) === size"' in drawer, "档位按钮没有 pressed 状态"
    assert drawer.count("<button") >= 1, "档位必须是 button，不能用 div"
    # 只有已加入工作台的卡才显示档位，避免对着一面墙外的卡调宽度。
    assert 'v-if="visibleSet.has(card.id)" class="wb-size-pick"' in drawer


def test_list_cards_read_row_limit_from_props() -> None:
    for name in ("MyTodoCard", "OverdueCard", "UpcomingScheduleCard", "PendingProcurementCard",
                 "MilestoneCard", "DataQualityCard", "MyProjectsCard"):
        source = _read(WORKBENCH / "cards" / f"{name}.vue")
        assert "rows?: number" in source, f"{name} 没有声明 rows 参数"
        assert "rowLimit(" in source, f"{name} 没有用 rowLimit 收紧上限"
    helpers = _read(WORKBENCH / "helpers.ts")
    assert "return Math.min(Math.floor(value), 20);" in helpers, "行数上限没有和后端页大小对齐"


def test_deliverables_document_the_sizes() -> None:
    doc = _read(DOC)
    assert "### 2.4 工作台卡片宽度档位" in doc
    for text in ("`sm` | 4 / 12", "`md` | 6 / 12", "`lg` | 8 / 12", "`xl` | 12 / 12"):
        assert text in doc, f"档位表缺 {text}"
    assert "version: 2" in doc
    assert "≤900px 全部单列" in doc


def test_card_catalog_matches_registry() -> None:
    """cards.ts 的 CARDS 与 registry.ts 的组件表必须一一对应（两边都改才不会漏）。"""
    cards = set(re.findall(r'\n    id: "(W\d\d)",', _read(CARDS)))
    registry = _read(WORKBENCH / "registry.ts")
    mapped = set(re.findall(r"^  (W\d\d): ", registry, flags=re.MULTILINE))
    assert cards == mapped, json.dumps({"cards_only": sorted(cards - mapped), "registry_only": sorted(mapped - cards)}, ensure_ascii=False)