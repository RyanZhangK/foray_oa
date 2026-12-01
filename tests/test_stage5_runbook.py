"""切流开关的后端契约测试。

切流是「把一部分人的旧门户改成只读」，它最危险的性质是能否安全地退。
所以这里只守后端能验证的那几条：切流写操作必须用写权限码（不能拿查询码放行），
以及探针 / 台账 / 反悔演练三个端点在后端确实存在。
"""

from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CUTOVER_CTRL = (
    ROOT / "foray-server" / "src" / "main" / "java" / "cn" / "foray" / "oa" / "server"
    / "controller" / "admin" / "legacy" / "ForayLegacyCutoverController.java"
)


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


def test_cutover_endpoints_exist_in_the_backend() -> None:
    """探针、台账、反悔演练三个端点在后端真实存在。

    这条是补一个真事故：曾经只在文档里写了 /foray/legacy/readonly、/foray/legacy/cutover
    和 /foray/legacy/cutover/rehearse 三个端点，讲得有模有样，后端一行实现都没有，
    而测试只校验文档字符串、从不检查「文档说的东西是不是真的存在」。
    教训：契约测试要钉真实源码，不能只钉文档字句。
    """
    src = CUTOVER_CTRL.read_text(encoding="utf-8")
    for method, path in (
        ("GetMapping", "/readonly"),
        ("GetMapping", "/cutover"),
        ("PutMapping", "/cutover"),
        ("PostMapping", "/cutover/rehearse"),
    ):
        assert f'@{method}("{path}")' in src, f"后端缺少 {method} {path}"