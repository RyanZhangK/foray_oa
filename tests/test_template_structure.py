"""模板结构合法性：用 Vue 自己的 SFC 编译器检查每个 .vue。

起因（2026-11-30）：App.vue 在 `<div v-else>` 内部又留了一条 `<MemberPage v-else />`，
`vue-tsc --noEmit` 直接通过，`vite build` 却抛 "@vue/compiler-core createCompilerError"。

教训：不要用正则去模拟 Vue 的模板规则——手写的「同缩进 / 相邻兄弟」规则在这个用例上
连续两次漏检。Vue 自己就会报 "v-else/v-else-if has no adjacent v-if or v-else-if."，
直接驱动真编译器的成本更低、结论也更可信。
"""
from __future__ import annotations

import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web"

_CHECKER = r"""
const { parse, compileTemplate } = require('@vue/compiler-sfc');
const fs = require('fs');
const path = require('path');

// 文件清单经 stdin 传入：命令行参数里放长数组会被 node 的 argv 解析拆坏
const files = fs.readFileSync(0, 'utf8').split('\n').filter(Boolean);
let failed = 0;
for (const file of files) {
  const source = fs.readFileSync(file, 'utf8');
  const { descriptor, errors } = parse(source, { filename: file });
  const problems = errors.map((e) => 'SFC: ' + (e.message || String(e)));
  if (descriptor.template) {
    const compiled = compileTemplate({
      source: descriptor.template.content,
      filename: file,
      id: 'probe',
    });
    for (const error of compiled.errors || []) {
      problems.push(error.message || String(error));
    }
  }
  if (problems.length > 0) {
    failed += 1;
    console.log('FAIL ' + path.relative(process.cwd(), file));
    for (const problem of problems) {
      console.log('  - ' + String(problem).slice(0, 200));
    }
  }
}
process.exit(failed === 0 ? 0 : 1);
"""


def _vue_files() -> list[Path]:
    return sorted((WEB / "src").rglob("*.vue"))


def test_vue_templates_compile() -> None:
    """每个页面/组件模板都要能被 @vue/compiler-sfc 编译（等价于 vite build 的模板检查）。"""
    files = _vue_files()
    assert files, "没找到任何 .vue 文件，路径可能变了"

    node = shutil.which("node")
    assert node, "需要 node 才能跑 Vue 编译器；CI 里请装 Node 或显式跳过本用例"
    assert (WEB / "node_modules" / "@vue" / "compiler-sfc").is_dir(), (
        "web/node_modules 里没有 @vue/compiler-sfc，先执行 npm install"
    )

    result = subprocess.run(
        [node, "-e", _CHECKER],
        cwd=WEB,
        input="\n".join(str(path) for path in files),
        capture_output=True,
        text=True,
        timeout=180,
    )
    assert result.returncode == 0, (
        "有模板编译不过（vite build 同样会失败）：\n" + (result.stdout or "") + (result.stderr or "")
    )


def test_page_templates_keep_one_root() -> None:
    """页面组件顶多两个根节点（页面本体 + 弹窗），多根会让 App.vue 的 :is 渲染出多余布局。"""
    for path in _vue_files():
        if path.name == "App.vue":
            continue
        text = path.read_text(encoding="utf-8")
        if "<template>" not in text:
            continue
        body = text.split("<template>", 1)[1].split("</template>")[0]
        roots = [
            line.strip()
            for line in body.splitlines()
            if line.strip().startswith("<") and not line.startswith(" ") and not line.lstrip().startswith("</")
        ]
        assert len(roots) <= 2, (
            f"{path.relative_to(ROOT)} 顶层元素有 {len(roots)} 个：{[r[:40] for r in roots]}"
        )
