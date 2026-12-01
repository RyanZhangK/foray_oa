"""阶段 4 前端页面的契约检查。

这些用例不跑浏览器、不跑 Vue 编译（那是 `npx vue-tsc --noEmit && npx vite build` 的活），
只钉住三件最容易在后续改动里悄悄走样的事：

1. 页面调的接口路径与后端控制器声明的路径**一致**——前后端各写一份字符串，
   拼错时编译期一切正常、上线才 404，是最贵的一类错；
2. 页面不自己算业务口径（72 小时临期、达标判定、完成率四舍五入），
   全部读后端字段——口径分叉比接口错更难查；
3. 不写裸色值与圆角——零圆角与酸性黄是 plan.md 里拍死的视觉约束。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web" / "src"
PAGES = WEB / "portal" / "pages"
APP = WEB / "App.vue"
API = WEB / "shared" / "api" / "foray.ts"
SERVER = ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"

STAGE4_PAGES = {
    "OverviewPage.vue": "/overview",
    "WorkbenchPage.vue": "/workbench",
    "QualityPage.vue": "/quality",
}


def read(path: Path) -> str:
    assert path.exists(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_stage4_pages_exist() -> None:
    for name in STAGE4_PAGES:
        assert (PAGES / name).exists(), f"阶段 4 页面缺失：web/src/portal/pages/{name}"


def test_pages_are_wired_into_app() -> None:
    app = read(APP)
    for name in STAGE4_PAGES:
        component = name[: -len(".vue")]
        assert f'import {component} from "./portal/pages/{name}"' in app, (
            f"App.vue 没引入 {component}；页面写了却没挂上是纯浪费"
        )
        assert component in app, f"App.vue 没有使用 {component}"
    # 主路由只覆盖导航项；迁移报告是数据质量页的附属视图，单独挂在一个入口上。
    # 2026-12 改版把一级页与钻取页分开登记（PAGES / DRILL_PAGES），两边都算已挂载
    paged = app.split("const PAGES")[1].split("};")[0] + app.split("const DRILL_PAGES")[1].split("};")[0]
    for component in ("OverviewPage", "WorkbenchPage", "QualityPage"):
        assert component in paged, f"App.vue 的 PAGES 映射里没有 {component}"


def test_pages_call_paths_that_backend_declares() -> None:
    """页面里的接口字符串必须是后端真实声明的路径后缀。"""
    controllers = {
        "ForayOverviewController.java": "/foray/overview",
        "ForayWorkbenchController.java": "/foray/workbench",
        "ForayMigrationController.java": "/foray/migration",
    }
    declared: list[tuple[str, str]] = []
    for file, prefix in controllers.items():
        path = SERVER / "controller" / "admin" / ("overview" if "Migration" not in file else "migration") / file
        text = read(path)
        base = re.search(r'@RequestMapping\("([^"]+)"\)', text)
        assert base, f"{file} 没有 @RequestMapping"
        for get in re.findall(r'@GetMapping\("([^"]*)"\)', text):
            declared.append((base.group(1) + get, file))

    for name, prefix in STAGE4_PAGES.items():
        page = read(PAGES / name)
        for call in re.findall(r'"/((?:overview|workbench|migration)/[a-z-]+)"', page):
            full = f"/{call}"
            assert any(full == path.removeprefix("/foray") for path, _ in declared), (
                f"{name} 调了 {full}，但后端没有声明这个路径；"
                f"已声明：{[p for p, _ in declared]}"
            )


def test_pages_do_not_recompute_business_rules() -> None:
    """临期 72h、达标 >30h、完成率四舍五入都只能来自后端。"""
    for name in STAGE4_PAGES:
        page = read(PAGES / name)
        # 只查模板与逻辑区，注释里解释口径是允许的（甚至鼓励）；
        # 因此先剥掉 JS 注释块与 HTML 注释，避免把说明文字当成计算逻辑。
        body = re.sub(r"/\*.*?\*/", "", page, flags=re.DOTALL)
        body = re.sub(r"<!--.*?-->", "", body, flags=re.DOTALL)
        # 模板里以名词形式提到「72h」「30 小时」是在描述后端口径，不算前端计算；
        # 真正的前端计算一定会出现算术符号，所以这里查「数字 + 运算符」的组合。
        assert not re.search(r"\b72\s*[*+\-/%]", body), f"{name} 自己算 72 小时临期"
        assert not re.search(r"\b30\s*[*+\-/%]", body), f"{name} 自己算 30 小时达标线"
        assert "* 200" not in body and "*2" not in body, f"{name} 自己算完成率"
    # 后端才是唯一口径来源
    assert "ForayDueRule.DUE_SOON_HOURS" in read(SERVER / "service" / "overview" / "ForayOverviewServiceImpl.java")
    assert "THRESHOLD_HOURS" in read(SERVER / "service" / "overview" / "ForayOverviewServiceImpl.java")


def test_pages_use_design_tokens_not_raw_values() -> None:
    for name in STAGE4_PAGES:
        page = read(PAGES / name)
        raw_colors = re.findall(r"#[0-9a-fA-F]{3,8}\b", page)
        assert not raw_colors, f"{name} 写了裸色值 {raw_colors}；一律用 var(--c-*)"
        # 阶段 5 起圆角是令牌（8px），页面可以引用 --radius*，但不能自己写死 px 值。
        for raw in re.findall(r"border-radius:\s*([^;]+);", page):
            assert "var(--radius" in raw or raw.strip() == "50%", (
                f"{name} 写了裸圆角值 {raw!r}；一律用 var(--radius*)"
            )
    for name in STAGE4_PAGES:
        page = read(PAGES / name)
        if "style scoped" in page:
            assert "var(--" in page, f"{name} 的样式区没有引用任何设计令牌"


def test_amount_and_hours_are_formatted_centrally() -> None:
    """后端 BigDecimal 序列化成字符串，金额与工时要走统一的格式化函数。"""
    api = read(API)
    for fn in ("formatAmount", "formatHours", "formatStamp", "formatPercent"):
        assert f"export function {fn}" in api or f"export const {fn}" in api, f"foray.ts 缺少 {fn}"
    assert "totalAmount: string | null" in api, "采购金额必须是 string（BigDecimal 序列化成字符串）"
    assert "hours: string | null" in api, "周工时必须是 string，不能当前端 number 用"

    workbench = read(PAGES / "WorkbenchPage.vue")
    assert "formatHours(data.attendance.hours)" in workbench, "工作台没有统一格式化周工时"
    overview = read(PAGES / "OverviewPage.vue")
    assert "formatAmount(" in overview, "总览没有统一格式化采购金额"


def test_quality_page_renders_negative_count_as_unknown() -> None:
    """后端单条口径失败返回 -1；页面必须显示「未知」，不能显示 0（0 会被读成通过）。"""
    page = read(PAGES / "QualityPage.vue")
    assert "count < 0" in page, "数据质量页没有区分「查询失败」与「0 条」"
    assert "未知" in page
    source = read(SERVER / "service" / "overview" / "ForayMigrationQualityServiceImpl.java")
    assert "return -1" in source or "-1" in source, "后端没有用 -1 表示口径查询失败"

# --- 登录态 ---------------------------------------------------------------
#
# 之前 forayFetch 从 localStorage 取 `foray.accessToken`，而全工程没有写入它的地方：
# 打开任何一页都是「账号未登录」，看着像后端坏了。下面三条钉住「有写入口、只有一处写、
# 用的是本人资料接口」——这三处退化都不会让编译失败，只会让人打不开系统。

SESSION = WEB / "shared" / "element" / "session.ts"
LOGIN_PAGE = PAGES / "LoginPage.vue"


def test_login_writes_the_token_foray_fetch_reads() -> None:
    theme = read(WEB / "shared" / "element" / "theme.ts")
    session = read(SESSION)
    key = re.search(r'localStorage\.getItem\("([^"]+)"\)', theme)
    assert key, "forayFetch 应当从 localStorage 读令牌"
    token_key = key.group(1)
    assert f'"{token_key}"' in session, f"session.ts 必须写入 {token_key}，否则前端永远 401"
    assert "auth/login" in session, "登录必须调 yudao 原生登录接口"


def test_login_state_has_a_single_owner() -> None:
    """令牌只允许 session.ts 写；页面拿到的是函数，不是存储键。"""
    for page in PAGES.glob("*.vue"):
        text = read(page)
        assert 'localStorage.setItem("foray.accessToken"' not in text, (
            f"{page.name} 直接写令牌，绕过了 session.ts——登出时清不干净"
        )
    assert 'localStorage.setItem(TOKEN_KEY' in read(SESSION)


def test_profile_uses_self_service_endpoint() -> None:
    """页头昵称必须走本人资料接口：/system/user/get 要 system:user:query，队员会 403。"""
    session = read(SESSION)
    assert "/admin-api/system/user/profile/get" in session
    assert '"/admin-api/system/user/get"' not in session, (
        "不能用 /system/user/get 取本人资料——普通队员调它会 403，页头退化成登录名"
    )


def test_login_offers_feishu_and_consumes_callbacks() -> None:
    """飞书登录入口与回调消费必须在登录页上，否则 plan.md §7 第 2 条只落地了后端。"""
    page = read(PAGES / "LoginPage.vue")
    assert "startFeishu" in page, "登录页没有飞书登录按钮"
    assert "consumeCallback" in page, "登录页没有消费飞书回调的 state/code"
    assert "onMounted" in page, "回调只在 mounted 时消费，不能等到用户点按钮"
    assert "window.history.replaceState" in page, "换完令牌要清掉地址栏票据，否则刷新会重复换"


def test_feishu_login_reuses_one_token_store() -> None:
    """两条登录路径必须落同一份令牌：各写一套就会出现「飞书能登但接口 401」。"""
    session = read(WEB / "shared" / "element" / "session.ts")
    # 注意 "export async function login" 是 "loginWithFeishu" 的前缀，要带括号精确匹配
    assert session.count("export async function login(") == 1
    assert session.count("export async function loginWithFeishu") == 1
    # 两条路径都调 storeSession，且 setItem(TOKEN_KEY) 只在 storeSession 里出现一次
    assert session.count("localStorage.setItem(TOKEN_KEY") == 1, (
        "写令牌的地方不止一处，容易出现只改了一边"
    )
    assert session.count("storeSession(") >= 3, "login 与 loginWithFeishu 都应该走 storeSession"


def test_feishu_login_does_not_guess_username() -> None:
    """后端 AuthLoginRespVO 没有 username，前端不能凭 userId 猜一个名字当登录名。"""
    session = read(WEB / "shared" / "element" / "session.ts")
    block = session.split("export async function loginWithFeishu(")[1].split("\n}")[0]
    assert "data.username" not in block, "飞书接口不回 username，读了会永远得到 undefined"
    assert "loadProfile" in session, "昵称要由本人资料接口回填"


def test_login_page_does_not_hardcode_environment_check() -> None:
    """是否 mock 由后端下发的 mock 标记决定，前端不自己判断「是不是开发环境」。"""
    page = read(PAGES / "LoginPage.vue")
    code = re.sub(r"/\*.*?\*/", "", page, flags=re.DOTALL)
    code = re.sub(r"//[^\n]*", "", code)
    assert "import.meta.env" not in code, "登录页不应按前端构建环境判断飞书是否可用"
    assert "target.mock" in code, "mock 提示要读后端返回的 mock 标记"


def test_process_target_endpoint_exists() -> None:
    """待办 VO 不带 businessKey，前端「从待办点进去看那一条」只能靠这个反查接口。"""
    controller = (
        SERVER / "controller" / "admin" / "task" / "ForayProcessTargetController.java"
    )
    assert controller.is_file(), "缺 /foray/process/target：前端无法把流程实例落回业务对象"
    text = controller.read_text(encoding="utf-8")
    assert '@RequestMapping("/foray/process")' in text
    assert '@GetMapping("/target")' in text
    # 运行的实例与已办完的实例都要能查，只查 RuntimeService 会让「我的已办」点不进去
    assert "HistoryService" in text and "createHistoricProcessInstanceQuery" in text
    assert "bpm:task:query" in text, "能看待办的人才需要这个解析"


def test_frontend_pages_read_process_instance_from_url() -> None:
    """待办点进来带的是 processInstanceId，不是业务 id；页面必须先换一次业务编号。

    两个业务页共用 useProcessDetail，所以这里钉的是公共 hook 的行为，
    并确认两个页面都真的用了它——各写一份最容易在「定位失败怎么办」上分叉。
    """
    api = read(API)
    assert "export async function fetchProcessTarget" in api
    assert "/process/target?processInstanceId=" in api

    hook = read(WEB / "shared" / "api" / "useProcessDetail.ts")
    assert 'new URLSearchParams(window.location.search).get("processInstanceId")' in hook
    assert "fetchProcessTarget" in hook
    # 定位失败必须静默回落，不能把用户从「验收」流程里甩出去
    assert "catch {" in hook
    assert "target.bizType === bizType" in hook, "应按页面自己的业务类型过滤，避免跳错页"

    for name, biz in (("TaskPage.vue", "task"), ("ProcurementPage.vue", "procurement")):
        page = read(PAGES / name)
        assert "useProcessDetail" in page, f"{name} 没接详情 hook"
        assert f'useProcessDetail<{biz.upper() if biz == "task" else "ProcurementRow"}>' in page or biz in page


def test_requested_id_is_cleared_after_close() -> None:
    """?id= 不清掉的话，关掉详情一刷新又弹出来。"""
    api = read(API)
    assert "export function clearRequestedId" in api
    assert "window.history.replaceState" in api.split("export function clearRequestedId")[1].split("\n}")[0]
    hook = read(WEB / "shared" / "api" / "useProcessDetail.ts")
    assert "clearRequestedId()" in hook.split("function closeDetail")[1].split("\n  }")[0]


def test_procurement_page_offers_detail_like_task_page() -> None:
    """采购批复的待办同样要能点进那一条；只做事项页会让采购待办落在列表页。"""
    page = read(PAGES / "ProcurementPage.vue")
    assert "useProcessDetail<ProcurementRow>" in page
    assert "/procurement/get?id=" in page
    assert "procurementApprovalText(detail)" in page, "详情要复用批复文案，不另行编一套"
