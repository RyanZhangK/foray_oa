"""plan.md 规划文档的结构化验收测试。

只断言文档结构与关键内容存在，不对规划质量做主观判断。
"""

import re
from pathlib import Path

根目录 = Path(__file__).resolve().parent.parent
文档 = 根目录 / "plan.md"

必备章节 = [
    "# Foray 战队新 OA 规划",
    "## 1. 现状与取舍",
    "## 2. 需要保留的业务规则",
    "## 3. yudao-cloud 模块映射",
    "## 4. 前端：保留旧门户的 UI 风格",
    "## 5. 阶段计划",
    "## 6. 关键技术设计",
    "## 7. 已拍板事项",
    "## 8. 风险与对策",
    "## 9. 明确不在范围内",
]

关键内容 = [
    "调试台",
    "飞书",
    "tokens.css",
    "shell.css",
    "components.css",
    "nav.ts",
    "foray-module-core",
    "foray-attendance",
    "foray-procurement",
    "yudao-module-bpm",
    "30h",
    "零圆角",
    "#FFFA00",
]

禁用词 = ["app_secret", "api_key", "token=", "密码："]


def 读取():
    assert 文档.is_file(), f"缺少 plan.md: {文档}"
    return 文档.read_text(encoding="utf-8")


def test_文档存在且非空():
    内容 = 读取()
    assert len(内容) > 2000, f"内容过短: {len(内容)} 字符"
    assert 内容.endswith("\n"), "文件应以换行结尾"


def test_必备章节齐全():
    内容 = 读取()
    缺失 = [章节 for 章节 in 必备章节 if 章节 not in 内容]
    assert not 缺失, f"缺少章节: {缺失}"


def test_关键内容齐全():
    内容 = 读取()
    缺失 = [词 for 词 in 关键内容 if 词 not in 内容]
    assert not 缺失, f"缺少关键内容: {缺失}"


def test_不含凭据字样():
    内容 = 读取().lower()
    命中 = [词 for 词 in 禁用词 if 词 in 内容]
    assert not 命中, f"疑似凭据字样: {命中}"


def test_阶段表含工期与出口条件():
    内容 = 读取()
    assert "| 阶段 |" in 内容, "缺少阶段计划表"
    assert "出口条件" in 内容, "阶段表应含出口条件列"
    行数 = len(re.findall(r"^\| [0-5] ", 内容, re.MULTILINE))
    assert 行数 >= 6, f"阶段行数不足: {行数}"


def test_范围排除项已声明():
    内容 = 读取()
    段 = 内容.split("## 9. 明确不在范围内", 1)
    assert len(段) == 2, "缺少不在范围内章节"
    正文 = 段[1]
    for 项 in ["飞书多维表格同步", "硬件调试台", "MCP"]:
        assert 项 in 正文, f"排除项未声明: {项}"