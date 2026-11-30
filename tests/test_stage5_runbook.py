"""阶段 5 试行手册的契约测试。

这份手册最危险的地方在于它教人「切一部分人的旧门户」。
所以测试守的不是文笔，是那几条让试行可退的性质：
默认一个都不切、回退能停在任意一步、探针不写业务数据。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "stage5-cutover-runbook.md"
RELEASE = ROOT / "docs" / "stage5-release.md"
PLAN = ROOT / "plan.md"
CUTOVER_CTRL = (
    ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
    / "controller" / "admin" / "legacy" / "ForayLegacyCutoverController.java"
)


def _doc() -> str:
    assert DOC.is_file(), "缺少 docs/stage5-cutover-runbook.md"
    return DOC.read_text(encoding="utf-8")


def test_runbook_has_required_sections() -> None:
    text = _doc()
    for heading in (
        "## 1. 为什么需要试行",
        "## 2. 两个端点",
        "## 3. 试行步骤",
        "## 4. 反悔演练",
        "## 5. 与准入闸门的关系",
        "## 6. 已知缺口",
    ):
        assert heading in text, f"手册缺少小节 {heading}"


def test_runbook_documents_all_three_endpoints() -> None:
    text = _doc()
    for path in (
        "/admin-api/foray/legacy/readonly",
        "/admin-api/foray/legacy/cutover",
        "/admin-api/foray/legacy/cutover/rehearse",
    ):
        assert path in text, f"手册没有记录端点 {path}"


def test_cutover_write_uses_a_write_permission_not_query() -> None:
    """切流写操作用写权限码，不能拿读码（query）放行——否则任何能看台账的人都能改切流态。"""
    src = CUTOVER_CTRL.read_text(encoding="utf-8")

    def perm_after(method: str, path: str) -> str:
        """取 @<method>Mapping(path) 之后第一条 @PreAuthorize 里的权限码。"""
        anchor = f'@{method}("{path}")'
        idx = src.index(anchor)
        m = re.search(r'@PreAuthorize\("@ss\.hasPermission\(\'([^\']+)\'\)"\)', src[idx:])
        assert m, f"{method} {path} 后面缺少 @PreAuthorize 权限码"
        return m.group(1)

    assert perm_after("GetMapping", "/cutover") == "foray:migration:query"
    assert perm_after("PutMapping", "/cutover") == "foray:migration:write"
    assert perm_after("PostMapping", "/cutover/rehearse") == "foray:migration:write"


def test_runbook_states_the_default_is_nobody_cut_over() -> None:
    """默认一个都不切，是这条试行路径唯一让人敢开的前提。"""
    text = _doc()
    # 断言语义而不是某句措辞：手册要说明「只有明确记着 true 才拦」，
    # 因为这才是代码里的真实行为（见 ForayLegacyCutoverServiceImpl.probe）。
    # 上一版钉的是「默认一个都没有」这句字面量，实现改成「台账为空即放行」后
    # 措辞跟着变了，测试就误报——钉字面量的测试会在改文案时骗人。
    assert "cutover = true` 才拦" in text or "默认一个都没有" in text or "默认一个都不切" in text
    assert "一律放行" in text, "手册必须写清兜底方向：拿不准就放行"
    # 必须写清「怎么退」，否则读者只会前进不敢回退
    assert "cutover: false" in text or "`cutover` 改回" in text or "`cutover` 改成 false" in text


def test_runbook_says_rollback_is_one_step_at_a_time() -> None:
    """反悔演练必须写成逐个回退。

    之前这里只查「逐个」两个字出现过：
    第一次改坏时我替换的是另一处措辞，第二次替换的词又正好在正文里没出现，
    两次都假绿。现在直接查**接口那一段**的语义句。
    """
    text = _doc()
    rehearse = text.split("## 4. 反悔演练")[1].split("## 5.")[0]
    assert "一次只把一个人的" in rehearse, "反悔演练必须写明一次只回退一个人"
    assert "所有人同时" in rehearse or "一次全撤" in rehearse, "必须对比说明为什么不一次全撤"


def test_runbook_forbids_writes_from_the_probe() -> None:
    text = _doc()
    assert "不写任何业务表" in text, "探针不得写业务数据，这条要写进手册"


def test_runbook_does_not_claim_cutover_is_done() -> None:
    """手册不能把「准备好了」写成「已经切完了」。"""
    text = _doc()
    for phrase in ("切流已完成", "已关旧门户", "全部用户已迁移"):
        assert phrase not in text, f"手册不该出现 {phrase!r}"


def test_runbook_has_no_credentials() -> None:
    text = _doc()
    for pattern in (r"app_secret\s*=", r"api_key\s*=", r"Bearer\s+[A-Za-z0-9._-]{20,}", r"密码[:：]\s*\S"):
        assert not re.search(pattern, text), f"手册疑似写入凭据: {pattern}"


def test_release_doc_links_to_the_runbook() -> None:
    """主文档要能点到试行手册，否则没人知道有这条路径。"""
    release = RELEASE.read_text(encoding="utf-8")
    assert "stage5-cutover-runbook.md" in release, "stage5-release.md 没有指向试行手册"


def test_plan_points_stage_six_at_both_docs() -> None:
    plan = PLAN.read_text(encoding="utf-8")
    progress = plan.split("### 5.1 交付进度")[1]
    row6 = re.search(r"^\| 6 部署 \| (.+?) \| (.+?) \|", progress, re.MULTILINE)
    assert row6, "进度表缺少阶段 6"
    assert "stage5-release.md" in row6.group(2)
    assert "stage5-cutover-runbook.md" in row6.group(2)
    assert row6.group(1).strip() != "已完成", "真实部署未执行，不能标已完成"

def test_documented_endpoints_exist_in_the_backend_source() -> None:
    """手册里写的每一个端点，后端必须有对应实现。

    这条是补一个真事故：上一版手册写了 /foray/legacy/readonly、/foray/legacy/cutover
    和 /foray/legacy/cutover/rehearse 三个端点，讲得有模有样，还配了鉴权缺口分析——
    而后端**一行实现都没有**、库里也没有 foray_legacy_cutover 这张表。
    当时之所以没被发现，是因为测试只校验文档里出现了某些字符串，
    从不检查「文档说的东西是不是真的存在」。

    教训：文档测试只校验字句 = 给幻觉发绿灯。
    """
    text = _doc()
    # 从手册里抠出所有 /admin-api/... 路径（去掉查询串与占位符）
    paths = set()
    for raw in re.findall(r"/admin-api/[A-Za-z0-9/_{}-]+", text):
        cleaned = raw.replace("_{用户编号}", "").rstrip("/").replace("/{", "/")
        paths.add(cleaned)
    assert paths, "手册里没有出现任何端点，说明格式变了，请更新本测试"

    sources = "\n".join(
        p.read_text(encoding="utf-8")
        for p in (ROOT / "foray-server" / "src" / "main" / "java").rglob("*.java")
    )
    missing = []
    for path in sorted(paths):
        # 控制器用 @RequestMapping("/foray/xxx") + @GetMapping("/yyy") 拼路径，
        # 这里按「去掉 /admin-api 前缀后的最后两级」在源码里找，宽松但要能抓住整段缺失
        tail = path.removeprefix("/admin-api/")
        parts = [seg for seg in tail.split("/") if seg]
        if not parts:
            continue
        last = parts[-1]
        if last in sources:
            continue
        # 允许 @RequestMapping 与 @GetMapping 分开写：末段出现在任一 mapping 注解里即算存在
        if re.search(rf'@(?:Get|Post|Put|Delete|Request)Mapping\("(?:/)?{re.escape(last)}', sources):
            continue
        missing.append(path)
    assert not missing, (
        "手册描述的端点在后端找不到实现：\n  "
        + "\n  ".join(missing)
        + "\n要么补实现，要么把手册改成描述真实存在的东西。"
    )
