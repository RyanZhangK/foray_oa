"""事项页与采购页的契约检查。

这两个页面是「只读列表」，看似简单，但有三处最容易在后续改动里悄悄走样：

1. 字段名拼错：TypeScript 接口只是编译期提示，后端改字段名时前端编译仍通过，
   页面上一片空白，且没有任何报错——所以要和后端 VO 的字段名对一遍；
2. 状态文案与后端枚举脱节：`exec_status` 是 0~4 的数字，页面自己维护一份中文表，
   枚举加值而文案没跟上时，用户会看到「状态 5」这种裸数字；
3. 页面重算业务口径：72 小时临期、金额合计都有唯一来源（后端），页面只能读。

这些断言只读源码，不跑浏览器（浏览器行为靠 `npx vue-tsc --noEmit` 与人工测试）。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web" / "src"
PAGES = WEB / "portal" / "pages"
API = WEB / "shared" / "api" / "foray.ts"
APP = WEB / "App.vue"
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
# 业务枚举在 core 模块里，不在 server——按 server 目录找会漏


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def field_names(java: str) -> set[str]:
    return set(re.findall(r"private\s+[\w<>\[\], .]+\s+(\w+);", java))


def test_task_page_fields_match_backend_vo() -> None:
    """TaskRow 的每个字段都要在 ForayTaskRespVO 里存在。"""
    interface = read(API).split("export interface TaskRow {")[1].split("}")[0]
    frontend = set(re.findall(r"^\s+(\w+)[?]?:", interface, re.MULTILINE))
    backend = field_names(read(list(SERVER.glob("controller/admin/core/vo/ForayTaskRespVO.java"))[0]))
    missing = sorted(frontend - backend)
    assert not missing, f"TaskRow 里这些字段后端 VO 没有：{missing}"


def test_procurement_page_fields_match_backend_vo() -> None:
    interface = read(API).split("export interface ProcurementRow {")[1].split("}")[0]
    frontend = set(re.findall(r"^\s+(\w+)[?]?:", interface, re.MULTILINE))
    backend = field_names(read(list(SERVER.glob("controller/admin/procurement/vo/ForayProcurementRespVO.java"))[0]))
    missing = sorted(frontend - backend)
    assert not missing, f"ProcurementRow 里这些字段后端 VO 没有：{missing}"


def test_task_status_text_covers_backend_enum() -> None:
    """TASK_STATUS_TEXT 的键必须与 ForayTaskStatusEnum 的值一一对应，不多不少。"""
    enum = read(ROOT / "foray-module-core" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "module" / "core" / "business" / "ForayTaskStatusEnum.java")
    backend = {int(value) for value in re.findall(r"\(\s*(\d+)\s*,", enum)}
    text_map = read(API).split("export const TASK_STATUS_TEXT")[1].split("};")[0]
    frontend = {int(key) for key in re.findall(r"^\s+(\d+):", text_map, re.MULTILINE)}
    assert frontend == backend, f"状态文案与后端枚举不一致：前端 {sorted(frontend)} / 后端 {sorted(backend)}"


def test_pages_do_not_recompute_business_rules() -> None:
    """72 小时口径、金额合计、达标判定都只在后端算一次。"""
    for name in ("TaskPage.vue", "ProcurementPage.vue"):
        text = read(PAGES / name)
        # 剥掉注释与样式块，只检查真正会执行的代码
        text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
        text = re.sub(r"<!--.*?-->", "", text, flags=re.DOTALL)
        text = re.sub(r"<style.*?</style>", "", text, flags=re.DOTALL)
        assert not re.search(r"\b72\s*[*/]", text), f"{name} 在页面里重算了 72 小时口径"
        assert "setHours(" not in text, f"{name} 自己算日期边界，应由后端给出 dueSoon/overdue"


def test_new_pages_are_routed_from_nav_hrefs() -> None:
    """PAGES 里的每个路径都必须是 nav.ts 里真实存在的 href，否则点不到。"""
    nav = read(WEB / "portal" / "nav.ts")
    hrefs = set(re.findall(r'href:\s*"([^"]+)"', nav))
    app = read(APP)
    pages_block = app.split("const PAGES: Record<string, unknown> = {")[1].split("};")[0]
    routed = set(re.findall(r'"([^"]+)":\s*\w+Page', pages_block))
    unknown = sorted(routed - hrefs)
    assert not unknown, f"这些路径不在导航里，用户点不到：{unknown}"


def test_pending_notes_are_not_repeated_for_routed_pages() -> None:
    """已接入的页面不能再留在 PENDING 里——否则说明两处配置打架。"""
    app = read(APP)
    pages_block = app.split("const PAGES: Record<string, unknown> = {")[1].split("};")[0]
    pending_block = app.split("const PENDING: Record<string, string> = {")[1].split("};")[0]
    routed = set(re.findall(r'"([^"]+)":\s*\w+Page', pages_block))
    pending = set(re.findall(r'"([^"]+)":', pending_block))
    overlap = sorted(routed & pending)
    assert not overlap, f"这些路径同时登记为已接入和占位：{overlap}"
