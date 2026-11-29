"""阶段 1 收口文档与实现保持同步。

文档最容易腐化的方式是「代码改了、文档还写着老地址」。这里不追求覆盖全部文字，
只把**最容易被引用错的硬事实**钉住：端点路径、环境变量名、四档菜单的实测结论、
以及必须如实保留的「未联调项」小节。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs/stage1-auth-and-theme.md"
DATA_DOC = ROOT / "docs/stage1-data.md"
ENV_EXAMPLE = ROOT / "docker/foray.env.example"
BASE_YAML = ROOT / "foray-server/src/main/resources/application.yaml"


def _text(path: Path) -> str:
    assert path.is_file(), f"缺少文件 {path.relative_to(ROOT)}"
    return path.read_text(encoding="utf-8")


def test_doc_exists_with_required_sections() -> None:
    doc = _text(DOC)
    for section in (
        "## 1. 三件事各自解决什么",
        "## 2. 飞书 SSO：凭据驱动的插件",
        "## 3. 组 / 角色口径",
        "## 4. Element Plus 白标",
        "## 7. 实测回执（2026-11-29）",
        "## 9. 未联调项（如实标注）",
        "## 10. 与 plan.md 的对应",
    ):
        assert section in doc, f"文档缺小节：{section}"


def test_documented_endpoints_match_controller() -> None:
    """文档里的三个入口必须真的存在于控制器里。"""
    doc = _text(DOC)
    controller = _text(
        ROOT / "foray-server/src/main/java/cn/foray/oa/server/controller/admin/feishu/ForayFeishuAuthController.java"
    )
    for path in ("/admin-api/foray/feishu/authorize-url", "/callback", "/mock-authorize"):
        assert path in doc, f"文档缺端点 {path}"
    for mapping in ('"/authorize-url"', '"/callback"', '"/mock-authorize"'):
        assert mapping in controller, f"控制器缺 {mapping}"


def test_documented_env_vars_exist_in_template() -> None:
    """文档提到的 FORAY_FEISHU_* 必须在 env 模板与 application.yaml 里都能对上。"""
    doc = _text(DOC)
    env = _text(ENV_EXAMPLE)
    yaml_text = _text(BASE_YAML)
    documented = set(re.findall(r"`(FORAY_FEISHU_[A-Z_]+)`", doc))
    assert documented, "文档没有列出任何 FORAY_FEISHU_* 变量"
    for var in documented:
        assert var in env, f"env 模板缺 {var}"
        suffix = var[len("FORAY_FEISHU_") :]
        assert f"FORAY_FEISHU_{suffix}" in yaml_text, f"application.yaml 未引用 {var}"


def test_four_role_tiers_are_documented_with_evidence() -> None:
    """四档菜单结论都要有实测行：超管 / 组长 / 队员 / 访客。"""
    doc = _text(DOC)
    for role in ("admin", "leader", "member"):
        assert f"role={role}" in doc, f"文档缺 role={role} 的实测回执"
    assert "访客（含未绑组）" in doc, "访客口径必须写明"
    # 组名必须与旧门户一致
    for name in ("机械", "硬件", "电控", "算法", "运营"):
        assert name in doc, f"文档缺组名 {name}"


def test_unverified_items_section_is_intact() -> None:
    """必须如实保留未联调项；不能为了好看把「未联调」删掉。"""
    doc = _text(DOC)
    section = doc.split("## 9. 未联调项（如实标注）")[1].split("## 10.")[0]
    assert "未联调" in section
    assert "FORAY_FEISHU_APP_ID" in section
    assert "原因" in section


def test_no_credentials_leaked_into_docs() -> None:
    """文档不得写真实凭据。"""
    for path in (DOC, DATA_DOC):
        text = _text(path)
        assert not re.search(r"cli_[0-9a-zA-Z]{16,}", text), f"{path.name} 里出现疑似真实 app_id"
        assert "app_secret=" not in text.lower(), f"{path.name} 里出现 secret 赋值"


def test_data_doc_points_to_auth_doc() -> None:
    """两份阶段 1 文档互相指路，避免读者在旧文档里找新结论。"""
    data_doc = _text(DATA_DOC)
    assert "docs/stage1-auth-and-theme.md" in data_doc
    assert "admin123" in data_doc, "stage1-data.md 的登录口令必须写实测正确的 admin123"


def test_pitfalls_are_recorded() -> None:
    """本轮踩过的单体化坑必须留在文档里，否则下一个人会重踩。"""
    doc = _text(DOC)
    for keyword in (
        "@AutoConfiguration",
        "yudao.tenant.enable",
        "ForayTenantContextFilter",
        "postService.getPostList",
        "parent_id IS NULL",
        "assign-user-role",
    ):
        assert keyword in doc, f"文档缺踩坑记录：{keyword}"