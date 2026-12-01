"""阶段 6 部署的 nginx 示例契约测试。

守住两点：
1. deploy/nginx.conf.example 真实存在、能指导把服务跑到局域网服务器上；
2. 它确实服务了前端构建产物并把 /admin-api 反代到后端（这是阶段 6 补的缺口）；
3. 不含真实口令/凭据。
"""

from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NGINX = ROOT / "deploy" / "nginx.conf.example"

REAL_SECRETS = [
    "foray-local-dev",
    "862ae3ad",
    "app_secret=",
    "Bearer ",
    "FORAY_DB_PASSWORD=foray",
    "FORAY_REDIS_PASSWORD=foray",
]


def test_nginx_example_exists() -> None:
    assert NGINX.exists(), "deploy/nginx.conf.example 应存在"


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


def test_nginx_example_contains_no_real_secrets() -> None:
    text = NGINX.read_text(encoding="utf-8")
    for secret in REAL_SECRETS:
        assert secret not in text, f"nginx 示例出现真实凭据：{secret}"