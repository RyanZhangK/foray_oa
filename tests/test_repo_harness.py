"""仓库自检脚本的契约测试。

有了 run-tests.sh，任何人（包括 CI 与后续接手的人）不必知道 pytest、不必装什么，
就能确认「这棵树现在是不是自洽的」。这里守住两件事：
脚本真的能跑通，以及它没有被写成「跑不通就放过」的样子。
"""

from __future__ import annotations

import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "run-tests.sh"


def test_harness_script_exists_and_is_executable() -> None:
    assert SCRIPT.is_file(), "仓库根缺少 run-tests.sh"
    assert SCRIPT.stat().st_mode & 0o111, "run-tests.sh 没有可执行位"


def test_harness_fails_loudly_instead_of_swallowing_errors() -> None:
    body = SCRIPT.read_text(encoding="utf-8")
    assert "set -euo pipefail" in body, "脚本必须遇到错误就停，不能把失败吞掉"
    # 反向断言：不允许出现「失败也返回 0」的写法，否则这个脚本只会给假绿灯。
    for pattern in ("|| true", "|| exit 0", "exit 0\n"):
        assert pattern not in body, f"run-tests.sh 里不该出现 {pattern!r}"


def test_harness_runs_the_real_suite() -> None:
    """真跑一次。慢约 1 秒，但要保证绿灯是它自己点亮的，不是我们口头说的。"""
    if shutil.which("bash") is None:  # pragma: no cover - 环境异常
        return
    # 关键：必须把本文件的用例全部排除在外。
    # 否则 run-tests.sh 会跑回这个测试、这个测试又调 run-tests.sh，
    # 子进程层层递归，直到超时——我第一次写就踩了这个死循环，跑了 300 秒才超时。
    result = subprocess.run(
        ["bash", str(SCRIPT), "--ignore", str(ROOT / "tests" / "test_repo_harness.py")],
        cwd=ROOT, capture_output=True, text=True, timeout=300,
    )
    assert result.returncode == 0, f"run-tests.sh 失败：\n{result.stdout[-2000:]}\n{result.stderr[-2000:]}"
    assert "passed" in result.stdout, f"没看到测试结果：\n{result.stdout[-2000:]}"


def test_readme_points_at_real_entry_points() -> None:
    """README 里点名的脚本与文件必须真实存在。

    新人拿到仓库先看 README，链接断了比没有 README 更糟——
    他会以为是自己环境坏了。
    """
    readme = ROOT / "README.md"
    assert readme.is_file(), "仓库根缺少 README.md"
    text = readme.read_text(encoding="utf-8")

    assert "./run-tests.sh" in text, "README 必须告诉人先跑自检"
    for path in ("plan.md", "docs/stage5-release.md", "docker/foray.env.example"):
        assert path in text, f"README 没提到 {path}"
        assert (ROOT / path).exists(), f"README 提到的 {path} 不存在"

    # README 里引用的每份 docs/*.md 也要落地
    import re

    for ref in set(re.findall(r"docs/stage[\w-]+\.md", text)):
        assert (ROOT / ref).exists(), f"README 引用了不存在的 {ref}"


def test_readme_documents_the_migration_port_trap() -> None:
    """迁移命令必须带 --server.port=0，这个坑值得写进 README。"""
    text = (ROOT / "README.md").read_text(encoding="utf-8")
    assert "--server.port=0" in text, "README 没提迁移命令必须换端口"
    assert "foray.migration.run=true" in text
