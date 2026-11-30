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


def test_attendance_page_fields_match_backend_vo() -> None:
    """考勤页读的字段必须在后端 VO 里存在（名字改了就白屏，编译期不报）。"""
    api = read(API)
    week_iface = api.split("export interface AttendanceWeek {")[1].split("}")[0]
    day_iface = api.split("export interface AttendanceDay {")[1].split("}")[0]
    week_vo = field_names(
        read(list(SERVER.glob("controller/admin/attendance/vo/ForayAttendanceWeekRespVO.java"))[0])
    )
    day_vo = field_names(
        read(list(SERVER.glob("controller/admin/attendance/vo/ForayAttendanceDayRespVO.java"))[0])
        if list(SERVER.glob("controller/admin/attendance/vo/ForayAttendanceDayRespVO.java"))
        else next(SERVER.glob("**/*DayRespVO.java"))
    )
    missing_week = sorted(set(re.findall(r"^\s+(\w+)[?]?:", week_iface, re.MULTILINE)) - week_vo)
    missing_day = sorted(set(re.findall(r"^\s+(\w+)[?]?:", day_iface, re.MULTILINE)) - set(day_vo) - {"day"})
    assert not missing_week, f"AttendanceWeek 里这些字段后端没有：{missing_week}"
    assert not missing_day, f"AttendanceDay 里这些字段后端没有：{missing_day}"


def test_attendance_page_never_lets_client_set_punch_time() -> None:
    """打卡时刻必须由服务端取当前时间：页面一旦传时间，考勤就失去意义。"""
    text = read(PAGES / "AttendancePage.vue")
    assert 'forayPost<PunchRow>(`/attendance/${kind}`, {})' in text, (
        "签到/签退请求体必须是空对象；传时间等于允许改打卡时刻"
    )
    for forbidden in ("checkInAt:", "checkOutAt:", "punchAt"):
        assert forbidden not in text, f"考勤页出现了 {forbidden}，说明在尝试指定打卡时刻"


def test_attendance_page_does_not_recompute_threshold() -> None:
    """恰好 30h 不算达标这种边界只能后端判：页面不得自己比较时长与阈值。"""
    text = read(PAGES / "AttendancePage.vue")
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    text = re.sub(r"<style.*?</style>", "", text, flags=re.DOTALL)
    assert "week.ok" in text or "member.ok" in text, "达标判定必须读后端 ok 字段"
    assert not re.search(r"(hours|Number\(week\.hours\))\s*[<>]=?\s*(threshold|30)", text), (
        "页面在自行比较时长与阈值，达标边界应在后端算"
    )


def test_attendance_page_has_no_manual_hours_edit() -> None:
    """阶段 3 拍板「严格」：缺一端计 0 且不允许手工补时长。"""
    text = read(PAGES / "AttendancePage.vue")
    # 只看会执行的代码：注释里「不允许手工补时长」正是这条规则的说明，不该被判违规
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    text = re.sub(r"<!--.*?-->", "", text, flags=re.DOTALL)
    text = re.sub(r"<style.*?</style>", "", text, flags=re.DOTALL)
    # 只查「能改时长」的入口：文案里写明「不支持补时长」是必要的提示，不算违规，
    # 真正要防的是出现输入框 / 提交时长的请求。
    for forbidden in ("v-model=\"hours\"", "/attendance/hours", "手动调整时长", "manual-hours"):
        assert forbidden not in text, f"考勤页出现「{forbidden}」，违背严格口径"


def test_project_and_schedule_fields_match_backend_vo() -> None:
    """项目页 / 日程页的字段名必须与后端 VO 对齐（改名时编译期不报、页面白屏）。"""
    api = read(API)
    for iface, vo_name in (
        ("ProjectRow", "ForayProjectRespVO.java"),
        ("ScheduleRow", "ForayScheduleRespVO.java"),
    ):
        block = api.split(f"export interface {iface} {{")[1].split("}")[0]
        frontend = set(re.findall(r"^\s+(\w+)[?]?:", block, re.MULTILINE))
        backend = field_names(read(list(SERVER.glob(f"**/{vo_name}"))[0]))
        missing = sorted(frontend - backend)
        assert not missing, f"{iface} 里这些字段后端没有：{missing}"


def test_project_page_uses_backend_progress_display() -> None:
    """零分母显示「暂无事项」而不是 0%：完成率展示串由后端给，页面不自己拼。"""
    text = read(PAGES / "ProjectPage.vue")
    assert "progressDisplay" in text, "项目页必须显示后端给的「暂无事项 / 3/8」口径"
    code = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    code = re.sub(r"<style.*?</style>", "", code, flags=re.DOTALL)
    assert not re.search(r"row\.done\s*/\s*row\.total", code), (
        "项目页在自算完成率，零分母时会显示 0%"
    )


def test_schedule_page_uses_backend_status_text() -> None:
    """日程状态有一组兼容别名（待进行/进行中/已结束 → 正常），归一逻辑只在后端。"""
    text = read(PAGES / "SchedulePage.vue")
    assert "statusText" in text, "日程页必须显示后端给的 statusText"
    # 只看会执行的代码：注释里解释「别名归一在后端」是必要的说明，不该判违规
    code = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    code = re.sub(r"<!--.*?-->", "", code, flags=re.DOTALL)
    code = re.sub(r"<style.*?</style>", "", code, flags=re.DOTALL)
    assert "待进行" not in code and "已结束" not in code, (
        "日程页自己映射了状态别名，与后端 statusText 口径分叉"
    )


def test_all_nav_pages_are_implemented() -> None:
    """导航里每一项都应落到真实页面；占位表应已清空。"""
    app = read(APP)
    pending_block = app.split("const PENDING: Record<string, string> = {")[1].split("};")[0]
    assert pending_block.strip() == "", f"仍有占位页未实现：{pending_block.strip()}"
