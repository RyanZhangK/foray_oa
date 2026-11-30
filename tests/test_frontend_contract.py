"""后端加了字段、前端没声明 —— 这类缺口要能被测试抓出来。

上面这批工作的由来：我在后端给五张业务表加了 `legacy_id`、给四个 RespVO 加了
`legacyId`，接口回执里也确认带出来了（`rectask-001` / `None` 分得清）。但前端的
`TaskRow` / `ProjectRow` / `ProcurementRow` 三个类型里一个字都没有，页面上因此
完全看不见，`vue-tsc` 也不会报错 —— 它只检查「用到的字段在不在类型里」，
不检查「接口返回的字段有没有人用」。

这一条是那类缺口里最容易被忽略的：**后端做完了、接口验过了、页面没反应**。
所以这里不逐个列字段名（那种测试改一次字段就要改一次），
而是从后端的 `*RespVO` 里反推字段名，再去前端类型里找。
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VO_DIRS = [
    ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
    / "controller" / "admin" / area / "vo" for area in ("core", "procurement")
]
FRONTEND = ROOT / "web" / "src" / "shared" / "api" / "foray.ts"

# 后端 RespVO → 前端行类型。只列「同一张列表页要展示」的那几对。
PAIRS = [
    ("ForayTaskRespVO.java", "TaskRow"),
    ("ForayProjectRespVO.java", "ProjectRow"),
    ("ForayProcurementRespVO.java", "ProcurementRow"),
    ("ForayScheduleRespVO.java", "ScheduleRow"),
]


def _vo_fields(filename: str) -> set[str]:
    for directory in VO_DIRS:
        path = directory / filename
        if path.exists():
            text = path.read_text(encoding="utf-8")
            return set(re.findall(r"private\s+\S+\s+(\w+);", text))
    raise AssertionError(f"找不到 {filename}")


def _frontend_fields(interface: str) -> set[str]:
    text = FRONTEND.read_text(encoding="utf-8")
    body = text.split(f"export interface {interface} {{", 1)[1].split("\n}", 1)[0]
    return set(re.findall(r"^\s+(\w+)\??:", body, re.MULTILINE))


def test_origin_column_reaches_the_frontend_types() -> None:
    """来源列必须在四个行类型里都有声明，否则接口给了前端也看不见。"""
    for filename, interface in PAIRS:
        fields = _frontend_fields(interface)
        assert "legacyId" in fields, (
            f"{interface} 没有 legacyId —— {filename} 带了来源列，但页面读不到。"
            "这条正是「后端做完、接口验过、页面没反应」的典型缺口")


def test_row_types_cover_the_vo_contract() -> None:
    """行类型声明的字段必须都是后端真的会返回的。

    反方向（后端有、前端没有）不在这里管：列表页本来就用不到全部字段；
    但前端声明了后端不返回的字段，等于类型在骗人，运行期永远是 undefined。
    """
    for filename, interface in PAIRS:
        vo = _vo_fields(filename)
        fe = _frontend_fields(interface)
        missing = sorted(field for field in fe if field not in vo)
        assert not missing, f"{interface} 声明了 {filename} 不返回的字段：{missing}"


def test_pages_mark_the_origin_visually() -> None:
    """差异回查要看的是页面，不是接口。

    标记的样式与文案不钉死（那是设计问题），只要求两个页面真的读了这一列。
    """
    for page in ("TaskPage.vue", "ProjectPage.vue"):
        text = (ROOT / "web" / "src" / "portal" / "pages" / page).read_text(encoding="utf-8")
        assert "row.legacyId" in text, f"{page} 没有渲染来源列，差异回查时看不出哪条是迁来的"
        # 要让鼠标停上去能看到旧记录编号，否则知道「是迁来的」也回不到那一条
        assert "旧飞书记录" in text, f"{page} 的来源标记没带旧记录编号提示"


def test_null_is_preserved_not_coerced() -> None:
    """前端类型必须是 `string | null`。

    写成 `string` 的话，`v-if="row.legacyId"` 依然能跑，但任何 `.trim()` 之类
    都会在运行期炸；而后端刻意用 NULL 表示「新系统内新建」，这个语义不能在类型层丢掉。
    """
    text = FRONTEND.read_text(encoding="utf-8")
    assert "legacyId: string | null;" in text, "legacyId 必须允许 null"
    count = text.count("legacyId: string | null;")
    assert count == 4, (
        f"legacyId 只在 {count} 个类型里声明；TaskRow / ProjectRow / ProcurementRow / ScheduleRow 四处都要有")