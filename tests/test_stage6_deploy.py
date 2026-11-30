"""阶段 6 部署交付物的静态契约测试。

守住三点：
1. 部署手册与 nginx 示例真实存在、内容能指导把服务跑到局域网服务器上；
2. nginx 示例确实服务了前端构建产物并反代 /admin-api（这是阶段 6 补的缺口）；
3. 两份文件都不含真实口令/凭据。
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = ROOT / "docs" / "stage6-deploy.md"
NGINX = ROOT / "deploy" / "nginx.conf.example"

REAL_SECRETS = [
    "foray-local-dev",
    "862ae3ad",
    "app_secret=",
    "Bearer ",
    "FORAY_DB_PASSWORD=foray",
    "FORAY_REDIS_PASSWORD=foray",
]


def test_deploy_doc_exists() -> None:
    assert DOC.exists(), "docs/stage6-deploy.md 应存在"


def test_nginx_example_exists() -> None:
    assert NGINX.exists(), "deploy/nginx.conf.example 应存在"


def test_deploy_doc_has_required_sections() -> None:
    text = DOC.read_text(encoding="utf-8")
    for header in ("## 2. 部署拓扑", "## 4. 构建", "## 5. 启动", "## 6. 前端为什么需要 nginx", "## 8. 部署后自检", "## 9. 已知缺口"):
        assert header in text, f"文档缺节：{header}"


def test_nginx_proxies_admin_api_to_backend() -> None:
    text = NGINX.read_text(encoding="utf-8")
    assert "location /admin-api/" in text
    assert "proxy_pass http://127.0.0.1:48080" in text


def test_nginx_serves_frontend_with_spa_fallback() -> None:
    text = NGINX.read_text(encoding="utf-8")
    # 前端是 history 路由，未知路径要回落 index.html
    assert "try_files $uri $uri/ /index.html" in text
    # 必须服务 web/dist（生产构建产物），而不是开发态 vite
    assert "web/dist" in text


def test_deploy_doc_points_at_real_artifacts() -> None:
    text = DOC.read_text(encoding="utf-8")
    # 后端 jar 与前端构建产物、真实启动命令与配置键都要出现
    assert "foray-server/target/foray-server-0.1.0-SNAPSHOT.jar" in text
    assert "npx vite build" in text
    assert "deploy/nginx.conf.example" in text
    assert "--spring.profiles.active=local" in text
    assert "FORAY_DB_HOST" in text and "FORAY_REDIS_HOST" in text


def test_deploy_doc_mentions_the_frontend_gap() -> None:
    text = DOC.read_text(encoding="utf-8")
    # 文档要说明「生产构建 web/dist 没有服务者」这个被 nginx 补上的缺口
    assert "web/dist" in text
    assert "不服务静态资源" in text


def test_deploy_artifacts_contain_no_real_secrets() -> None:
    for path in (DOC, NGINX):
        text = path.read_text(encoding="utf-8")
        for secret in REAL_SECRETS:
            assert secret not in text, f"{path.name} 出现真实凭据：{secret}"


def test_deploy_doc_points_at_existing_cutover_docs() -> None:
    """文档引用的前序文档必须真实存在，避免浮动引用。"""
    text = DOC.read_text(encoding="utf-8")
    for ref in re.findall(r"\]\(\./(stage5-release\.md|stage5-cutover-runbook\.md)\)", text):
        assert (ROOT / "docs" / ref).exists(), f"引用的文档不存在：{ref}"