"""plan.md 第 7 节「已拍板事项」的锁定测试。

为什么单独一个文件：第 7 节的结论会驱动阶段 1~5 的排期与工作量，
一旦有人把结论改回「待定」，本文件必须先红，避免规划与实现悄悄分叉。
只断言文档里写明了什么，不评判决策本身是否合理。
"""

import re
from pathlib import Path

根目录 = Path(__file__).resolve().parent.parent
文档 = 根目录 / "plan.md"
设计系统 = 根目录 / "docs" / "design-system.md"
令牌 = 根目录 / "web" / "src" / "shared" / "styles" / "tokens.css"
忽略清单 = 根目录 / ".gitignore"

第7节标题 = "## 7. 已拍板事项"
第7节截止标题 = "## 8. 风险与对策"

必需忽略项 = ["__pycache__/", ".pytest_cache/", ".dsh/"]


def 全文():
    assert 文档.is_file(), f"缺少 plan.md: {文档}"
    return 文档.read_text(encoding="utf-8")


def 第7节():
    内容 = 全文()
    起 = 内容.find(第7节标题)
    assert 起 >= 0, f"缺少章节 {第7节标题}"
    止 = 内容.find(第7节截止标题, 起)
    assert 止 > 起, "第 7 节之后找不到第 8 节，章节顺序异常"
    return 内容[起:止]


def test_第7节不再是待拍板():
    段 = 第7节()
    assert "待拍板" not in 段, "第 7 节仍残留「待拍板」措辞"
    assert "2026-11-28" in 段, "第 7 节应标注拍板日期"
    # 五条结论必须编号齐全
    编号 = re.findall(r"^\d+\. \*\*(.+?)[：:]", 段, re.MULTILINE)
    assert len(编号) == 5, f"结论条目应为 5 条，实际 {len(编号)}: {编号}"


def test_结论1_一次性迁移且旧门户只读两周():
    段 = 第7节()
    assert "一次性迁移" in 段, "结论 1 应写明一次性迁移"
    assert "新的 SQL 库" in 段, "结论 1 应写明迁移目标是新的 SQL 库"
    assert "不保留飞书只读对照" in 段, "结论 1 应写明不保留飞书只读对照"
    assert "2 周只读" in 段, "结论 1 应写明旧门户保留 2 周只读窗口"
    assert "1 个月" not in 段, "旧的「只读 1 个月」建议已被推翻，不应残留"


def test_结论2_继续飞书登录():
    段 = 第7节()
    assert "继续使用飞书登录" in 段 or "是否继续用飞书登录：继续" in 段, "结论 2 应写明继续用飞书登录"
    assert "SSO 插件" in 段 and "必需" in 段, "结论 2 应写明 SSO 插件是必需项"
    assert "复活" in 段, "结论 2 应写明停用账号不得经自助注册复活"


def test_结论3_通讯录一次性拉取():
    段 = 第7节()
    assert "通讯录" in 段 and "一次性拉取" in 段, "结论 3 应写明通讯录一次性拉取"
    assert "不另建成员管理" in 段, "结论 3 应写明不另建成员管理"


def test_结论4_全站响应式加打卡页():
    段 = 第7节()
    assert "全站响应式" in 段, "结论 4 应写明全站响应式适配"
    assert "打卡页" in 段, "结论 4 应写明轻量打卡页"
    assert "44px" in 段, "结论 4 应写明点击区下限 44px"


def test_结论5_前端改现代框架重制():
    段 = 第7节()
    # 已作废「白标主题 / 保留旧门户视觉」的老结论，改为在现代 UI 框架上重制
    assert "白标" in 段 and "重制" in 段, "结论 5 应记录前端从白标方案改为重制"
    assert "theme" in 段 and "session" in 段, "结论 5 应保留可复用的 fetch 封装与登录态"


def test_字体改为鸿蒙且不迁二进制():
    内容 = 全文()
    段落 = 内容.split("## 7. 已拍板事项", 1)[1]
    assert "HarmonyOS Sans" in 段落, "第 7 节应写明字体改为 HarmonyOS Sans"
    assert "不迁移" in 段落, "第 7 节应写明不迁移字体二进制"
    # 4.1 资产表的字体行不得再指向旧字体目录
    资产表 = 内容.split("### 4.1", 1)[1].split("### 4.2", 1)[0]
    assert "`/ui/fonts`" not in 资产表, "4.1 资产表仍在引用旧字体目录 /ui/fonts"
    for 旧字体 in ["Foray Sans", "Novecento Wide", "Gilroy", "Space Grotesk"]:
        字体行 = 资产表.split("| 字体 |")[1].split("\n")[1]
        声明的是否分发 = 字体行.rsplit("不再随仓库分发", 1)[0]
        assert 旧字体 not in 声明的是否分发, f"字体行仍在声明分发旧字体 {旧字体}"
    assert "HarmonyOS Sans" in 资产表, "4.1 资产表应写明 HarmonyOS Sans"


def test_阶段表与结论一致():
    内容 = 全文()
    表 = 内容.split("## 5. 阶段计划", 1)[1].split("## 6.", 1)[0]
    assert "全站响应式" in 表, "阶段 1 出口应含全站响应式"
    assert "打卡页" in 表, "阶段 3 应含移动端打卡页"
    assert "验收" in 表, "阶段 5 应改为验收：服务/客户端启动成功"
    assert "局域网" in 表, "阶段 6 应新增为部署至局域网测试服务器"
    assert "2 周" in 内容, "第 7 节应写明旧门户只读窗口 2 周"
    assert "旧门户转只读 1 个月" not in 表, "仍残留「转只读 1 个月」的旧口径"
    assert "双跑对照" not in 表, "一次性迁移不需要双跑对照"


def test_设计系统文档与拍板一致():
    正文 = 设计系统.read_text(encoding="utf-8")
    样式 = 令牌.read_text(encoding="utf-8")
    assert "HarmonyOS Sans" in 正文, "设计系统文档应记录鸿蒙字体拍板"
    assert "HarmonyOS Sans" in 样式, "tokens.css 应声明 HarmonyOS Sans 字体族"
    assert "@font-face" not in 样式, "tokens.css 不应再引入字体二进制"
    assert "ui/fonts" not in 样式, "tokens.css 不应引用旧字体目录"


def test_gitignore_覆盖生成物():
    assert 忽略清单.is_file(), "仓库根缺少 .gitignore"
    行 = [x.strip() for x in 忽略清单.read_text(encoding="utf-8").splitlines()]
    缺失 = [项 for 项 in 必需忽略项 if 项 not in 行]
    assert not 缺失, f".gitignore 缺少条目: {缺失}"