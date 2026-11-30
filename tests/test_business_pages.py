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


def test_nav_and_page_registry_agree() -> None:
    """导航与页面注册表必须一一对应：只登记不接页面会白屏，只接不登记则点不到。"""
    app = read(APP)
    pages_block = app.split("const PAGES: Record<string, unknown> = {")[1].split("};")[0]
    routed = set(re.findall(r'"([^"]+)":\s*\w+Page', pages_block))
    nav = read(ROOT / "web" / "src" / "portal" / "nav.ts")
    nav_hrefs = set(re.findall(r'href:\s*"([^"]+)"', nav))
    missing = sorted(nav_hrefs - routed)
    extra = sorted(routed - nav_hrefs)
    assert not missing, f"导航里有这些入口但没接页面（会白屏）：{missing}"
    assert not extra, f"这些页面登记了但导航里点不到：{extra}"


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
    # 占位页机制已整体删除：留一个空表，以后就能悄悄把某项接回占位而不被测试发现
    assert "PENDING" not in app, "App.vue 又出现了占位页机制"


def test_create_forms_only_post_declared_endpoints() -> None:
    """四个新建表单提交的路径必须在后端控制器里真实存在（拼错就是点了没反应）。"""
    # 后端是「类上 /foray/xxx + 方法上 /create」两段拼出来的，
    # 记录集合必须按「类前缀 + 方法路径」拼好后比较，不能直接去源码里搜 "/task/create"。
    declared: set[str] = set()
    for file in SERVER.glob("controller/admin/*/*Controller.java"):
        source = read(file)
        prefix_match = re.search(r'@RequestMapping\("([^"]+)"\)', source)
        if not prefix_match:
            continue
        prefix = prefix_match.group(1).removeprefix("/foray")
        for method_path in re.findall(r'@(?:Get|Post|Put|Delete)Mapping\("([^"]+)"\)', source):
            declared.add(prefix + method_path)
    for page, path in (
        ("TaskPage.vue", "/task/create"),
        ("ProcurementPage.vue", "/procurement/create"),
        ("ProjectPage.vue", "/project/create"),
        ("SchedulePage.vue", "/schedule/create"),
    ):
        text = read(PAGES / page)
        assert f'"{path}"' in text, f"{page} 没有提交 {path}"
        assert path in declared, f"后端没有 {path} 这个接口"


def test_create_forms_send_backend_required_fields() -> None:
    """必填项字段名要和 SaveReqVO 的字段名逐字一致（ownerDeptId / groupDeptIds / startTime）。"""
    task = read(PAGES / "TaskPage.vue")
    assert "ownerDeptId" in task, "事项表单必须发 ownerDeptId（后端 @NotNull）"
    procurement = read(PAGES / "ProcurementPage.vue")
    assert "groupDeptIds" in procurement, "采购表单必须发 groupDeptIds（后端 @NotNull）"
    schedule = read(PAGES / "SchedulePage.vue")
    assert "startTime" in schedule, "日程表单必须发 startTime（后端 @NotNull）"


def test_group_selects_use_backend_dept_lookup() -> None:
    """组下拉的值必须是后端给的 dept id：前端硬编码组名到 id 的映射会在换库后静默错。"""
    for page in ("ProcurementPage.vue", "ProjectPage.vue"):
        text = read(PAGES / page)
        assert '"/me/depts"' in text, f"{page} 没有用 /me/depts 取部门编号"
        code = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
        assert not re.search(r"(155|156|157|158|159)\b", code), (
            f"{page} 出现了硬编码的组部门编号"
        )


def test_forms_do_not_invent_validation_messages() -> None:
    """校验话术只来自后端：前端不自己写「不能为空」这类提示（否则两份措辞会分叉）。"""
    for page in ("TaskPage.vue", "ProcurementPage.vue", "ProjectPage.vue", "SchedulePage.vue"):
        text = read(PAGES / page)
        # 先剥注释：注释里写「让后端回它那句『主责组不能为空』」正是在解释不自己校验
        code = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
        code = re.sub(r"//[^\n]*", "", code)
        code = re.sub(r"<!--.*?-->", "", code, flags=re.DOTALL)
        assert "不能为空" not in code, f"{page} 自己写了「不能为空」校验话术，应交给后端"


def test_backend_exposes_my_depts_endpoint() -> None:
    """详情：/me/depts 只返回本人可见组，不能变成全量部门表。"""
    controller = read(SERVER / "controller/admin/group/ForayGroupController.java")
    assert '@GetMapping("/me/depts")' in controller
    assert "resolveMyDeptIds" in controller
    service = read(SERVER / "service/group/ForayGroupMappingServiceImpl.java")
    block = service.split("public Map<String, Long> resolveMyDeptIds(Long userId) {")[1].split("\n    }")[0]
    assert "getUserGroups(userId)" in block, "必须按本人可见组过滤，不能返回全量部门"


def test_schedule_page_filter_is_pushed_into_sql() -> None:
    """日程可见性必须下推到 SQL：查全量再在内存筛会把 total 算错、分页跳数据。"""
    mapper = read(SERVER / "dal/mysql/schedule/ForayScheduleMapper.java")
    block = mapper.split("default PageResult<ForayScheduleDO> selectPage(")[1].split("\n    }")[0]
    assert "getVisibleDeptIds" in block, "分页 SQL 没读可见组，等于没做数据权限"
    assert "inSql(" in block, "可见性必须拼进 SQL，不能只在内存过滤"
    assert "foray_schedule_participant" in block, "「参与人是我」也是可见路径，要算进 SQL"

    service = read(SERVER / "service/schedule/ForayScheduleServiceImpl.java")
    method = service.split("public PageResult<ForayScheduleRespVO> getSchedulePage")[1].split("\n    }")[0]
    assert "page.getTotal()" in method, "total 必须用数据库返的，不能拿本页条数凑"
    assert "setVisibleUserId" in method, "参与人可见路径要把调用者编号传下去"


def test_empty_schedule_group_is_rejected_for_regular_users() -> None:
    """空组别等于「谁都看不见」：普通用户建日程必须被拒，不能造出创建者也打不开的行。"""
    service = read(SERVER / "service/schedule/ForayScheduleServiceImpl.java")
    block = service.split("private void requireGroupsWritable(")[1].split("\n    }")[0]
    assert "SCHEDULE_GROUP_REQUIRED" in block, "空组别要显式拒绝"
    assert block.index("SCHEDULE_GROUP_REQUIRED") < block.index("return;") or "isAllGroups" in block, (
        "只有全量可见的人才能跳过组别校验"
    )
    codes = read(SERVER / "enums/ForayErrorCodeConstants.java")
    assert "SCHEDULE_GROUP_REQUIRED" in codes

    page = read(PAGES / "SchedulePage.vue")
    assert "groupDeptIds" in page, "日程表单必须提交组别"


def test_create_forms_support_collaboration() -> None:
    """协作组与参与人是「别的组也能看到」的唯一途径，表单必须能填。"""
    task = read(PAGES / "TaskPage.vue")
    assert "collabDeptIds" in task, "事项表单缺协作组：别的组看不到这条事项"
    project = read(PAGES / "ProjectPage.vue")
    assert "collabDeptIds" in project, "项目表单缺协作组"
    schedule = read(PAGES / "SchedulePage.vue")
    assert "draft.groupDeptIds" in schedule, "日程应支持多组（团队日程天然跨组）"


def test_task_form_does_not_invent_member_picker() -> None:
    """负责人下拉需要组→成员接口，这一轮没有；不允许前端自己拼一个成员列表。"""
    task = read(PAGES / "TaskPage.vue")
    assert "ownerUserIds" not in task.split("<template>")[0], (
        "事项表单出现了 ownerUserIds，说明在前端自己挑负责人"
    )


def test_delete_permission_follows_stage0_spec() -> None:
    """删除按阶段 0 对照表 §2.8.2 给到组长/维护者，不是只有 ADMIN。

    收窄到 ADMIN 会让组长建错一条就删不掉（权限码 403，接口层却已放行）。
    """
    service = read(SERVER / "service/group/ForayGroupMappingServiceImpl.java")
    block = service.split("private static boolean isActionAllowed(")[1].split("\n    }")[0]
    assert 'return !"delete".equals(action);' not in block, "删除又被收窄成只有 ADMIN"
    assert "return true;" in block.split('if ("approve".equals(action))')[1], (
        "组长与维护员应拿到删除权限"
    )
    # 队员仍然不删：MEMBER 分支只给 query/create/punch
    member_block = block.split("if (roleEnum == ForayRoleEnum.MEMBER) {")[1].split("}")[0]
    assert '"delete"' not in member_block, "队员不应有删除权限"


def test_list_pages_offer_delete_entry() -> None:
    """四个列表页都要能删：否则用户手动测试时建错的数据永远留在库里。"""
    for page in ("TaskPage.vue", "ProcurementPage.vue", "ProjectPage.vue", "SchedulePage.vue"):
        text = read(PAGES / page)
        assert "DeleteButton" in text, f"{page} 没有删除入口"
        assert re.search(r"/\w+/delete\?id=\$\{row\.id\}", text), f"{page} 的删除路径没带行编号"


def test_delete_button_uses_backend_message() -> None:
    """删不掉时显示后端 msg：前端不自己编「无权限」类文案。"""
    button = read(ROOT / "web" / "src" / "shared" / "ui" / "DeleteButton.vue")
    assert "forayDelete" in button
    assert 'emit("failed"' in button, "失败要抛给父页面展示后端 msg"
    code = re.sub(r"/\*.*?\*/", "", button, flags=re.DOTALL)
    code = re.sub(r"//[^\n]*", "", code)
    assert "无权限" not in code
