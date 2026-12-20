/**
 * 交互测试的可见元素操作：Element Plus 的抽屉 / 弹窗关闭后会留在 DOM 里（display:none），
 * 所以测试相关的点击与填写都必须限定在「当前可见」的容器里，否则会点到旧弹窗的按钮。
 */

const VIS = `(el) => {
  if (!el || !el.isConnected) return false;
  const style = getComputedStyle(el);
  if (style.display === 'none' || style.visibility === 'hidden' || style.pointerEvents === 'none') return false;
  const rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}`

const NORM = `(text) => String(text || '').replace(/\\s+/g, ' ').trim()`

/** 在指定容器里找可见元素：within 为 null 表示 body；返回 element 或 null */
function scopeExpr(within) {
  if (!within) return `document.body`
  return `(Array.from(document.querySelectorAll(${JSON.stringify(within)})).filter(${VIS}).pop() || null)`
}

async function evalScopeClick(page, within, text, { includes = false } = {}) {
  return page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const scope = ${scopeExpr(within)};
      if (!scope) return 'no-scope';
      const wanted = norm(${JSON.stringify(text)});
      const candidates = Array.from(scope.querySelectorAll('button, a, [role="button"]')).filter(vis);
      const target = candidates.find((el) => {
        const label = norm(el.textContent) || (el.getAttribute('aria-label') || '').trim() || (el.getAttribute('title') || '').trim();
        return ${includes ? 'label.includes(wanted)' : 'label === wanted'};
      });
      if (!target) return 'missing';
      if (target.disabled || target.getAttribute('aria-disabled') === 'true' || target.classList.contains('is-disabled')) return 'disabled';
      target.scrollIntoView({ block: 'center', inline: 'center' });
      target.click();
      return 'clicked';
    })()`,
    { label: `click "${text}" in ${within || 'body'}` },
  )
}

async function click(page, within, text, opts) {
  const result = await evalScopeClick(page, within, text, opts)
  if (result !== 'clicked') throw new Error(`点击失败（${result}）：${within || 'body'} 内的 "${text}"`)
}

/** 按钮 / 链接在容器内可见（用于断言显隐） */
async function hasAction(page, within, text, { includes = false } = {}) {
  return page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const scope = ${scopeExpr(within)};
      if (!scope) return false;
      const wanted = norm(${JSON.stringify(text)});
      return Array.from(scope.querySelectorAll('button, a, [role="button"]')).filter(vis).some((el) => {
        const label = norm(el.textContent) || (el.getAttribute('aria-label') || '').trim() || (el.getAttribute('title') || '').trim();
        return ${includes ? 'label.includes(wanted)' : 'label === wanted'};
      });
    })()`,
  )
}

/** 页面正文 / 页面区域是否包含某段文字（可见元素） */
async function hasText(page, within, text) {
  return page.eval(
    `(() => {
      const vis = ${VIS};
      const scope = ${scopeExpr(within)};
      if (!scope) return false;
      return JSON.stringify(scope.innerText || scope.textContent || '').includes(${JSON.stringify(text)});
    })()`,
  )
}

async function text(page, within) {
  const value = await page.eval(
    `(() => { const scope = ${scopeExpr(within)}; return scope ? (scope.innerText || scope.textContent || '') : null })()`,
  )
  return value === null ? null : value.replace(/\s+/g, ' ').trim()
}

/** 找到包含指定文字的行（article / tr / li 等），返回其可见文字 */
async function rowTexts(page, rowText, selector = 'article') {
  return page.eval(
    `(() => {
      const vis = ${VIS};
      const rows = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).filter(vis);
      const target = rows.find((el) => JSON.stringify(el.innerText || '').includes(${JSON.stringify(rowText)}));
      return target ? target.innerText.replace(/\\s+/g, ' ').trim() : null;
    })()`,
  )
}

/**
 * 在包含 rowText 的可见行内点击文字按钮。
 * 用于列表里的「转组 / 离队 / 撤回 / 标为已读」等按行操作。
 */
async function clickRowAction(page, rowText, actionText, { selector = 'article', includes = false } = {}) {
  const result = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const rows = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).filter(vis);
      const row = rows.find((el) => JSON.stringify(el.innerText || '').includes(${JSON.stringify(rowText)}));
      if (!row) return 'no-row';
      const wanted = norm(${JSON.stringify(actionText)});
      const target = Array.from(row.querySelectorAll('button, a, [role="button"]')).filter(vis).find((el) => {
        const label = norm(el.textContent);
        return ${includes ? 'label.includes(wanted)' : 'label === wanted'};
      });
      if (!target) return 'missing';
      if (target.disabled || target.classList.contains('is-disabled')) return 'disabled';
      target.scrollIntoView({ block: 'center', inline: 'center' });
      target.click();
      return 'clicked';
    })()`,
    { label: `row "${rowText}" click "${actionText}"` },
  )
  if (result !== 'clicked') throw new Error(`行内点击失败（${result}）："${rowText}" 的 "${actionText}"`)
}

/** 行内是否存在某个文字按钮（不点击） */
async function hasRowAction(page, rowText, actionText, { selector = 'article', includes = false } = {}) {
  return page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const rows = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).filter(vis);
      const row = rows.find((el) => JSON.stringify(el.innerText || '').includes(${JSON.stringify(rowText)}));
      if (!row) return false;
      const wanted = norm(${JSON.stringify(actionText)});
      return Array.from(row.querySelectorAll('button, a, [role="button"]')).filter(vis).some((el) => {
        const label = norm(el.textContent);
        return ${includes ? 'label.includes(wanted)' : 'label === wanted'};
      });
    })()`,
  )
}

/** 按 placeholder 填写可见输入框 / 文本域 */
async function fillPlaceholder(page, placeholder, value, { within = null } = {}) {
  const result = await page.eval(
    `(() => {
      const vis = ${VIS};
      const scope = ${scopeExpr(within)};
      if (!scope) return 'no-scope';
      const el = Array.from(scope.querySelectorAll('input, textarea')).filter(vis)
        .find((node) => node.getAttribute('placeholder') === ${JSON.stringify(placeholder)});
      if (!el) return 'missing';
      if (el.disabled || el.readOnly) return 'disabled';
      const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
      el.focus();
      if (setter) setter.call(el, ${JSON.stringify(value)}); else el.value = ${JSON.stringify(value)};
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      el.blur();
      return 'filled';
    })()`,
    { label: `fill "${placeholder}"` },
  )
  if (result !== 'filled') throw new Error(`填写失败（${result}）：placeholder "${placeholder}"`)
}

/** 按表单项的标签文字填写该表单项里的输入框 */
async function fillByLabel(page, label, value, { within = null } = {}) {
  const result = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const scope = ${scopeExpr(within)};
      if (!scope) return 'no-scope';
      const items = Array.from(scope.querySelectorAll('.el-form-item')).filter(vis);
      const item = items.find((node) => {
        const labelEl = node.querySelector('.el-form-item__label');
        const labelText = norm(labelEl ? labelEl.textContent : '');
        return labelText === norm(${JSON.stringify(label)}) || labelText.includes(norm(${JSON.stringify(label)}));
      });
      if (!item) return 'no-item';
      // 日期选择器的输入框也是 role=combobox，但它是唯一可键入的；普通下拉没有可写 input
      const dateEditor = Array.from(item.querySelectorAll('.el-date-editor')).filter(vis)[0];
      const el =
        (dateEditor &&
          Array.from(dateEditor.querySelectorAll('input')).filter(vis)
            .find((node) => node.getAttribute('type') !== 'hidden')) ||
        Array.from(item.querySelectorAll('input, textarea')).filter(vis)
          .find((node) => node.getAttribute('type') !== 'hidden' && node.getAttribute('role') !== 'combobox');
      if (!el) return 'no-input';
      if (el.disabled || el.readOnly) return 'disabled';
      const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
      el.focus();
      if (setter) setter.call(el, ${JSON.stringify(value)}); else el.value = ${JSON.stringify(value)};
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      el.blur();
      return 'filled';
    })()`,
    { label: `fill by label "${label}"` },
  )
  if (result !== 'filled') throw new Error(`按标签填写失败（${result}）："${label}"`)
}

/** 打开可见的 el-select（按 placeholder 或表单项标签定位），点选下拉项 */
async function chooseOption(page, finder, optionText, { within = null } = {}) {
  const opened = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const scope = ${scopeExpr(within)};
      if (!scope) return 'no-scope';
      let host = null;
      if (${JSON.stringify(finder.kind)} === 'index') {
        const select = Array.from(scope.querySelectorAll('.el-select')).filter(vis)[${JSON.stringify(finder.index ?? 0)}];
        host = select ? select.querySelector('.el-select__wrapper') || select : null;
      } else if (${JSON.stringify(finder.kind)} === 'placeholder') {
        const selects = Array.from(scope.querySelectorAll('.el-select')).filter(vis);
        const select = selects.find((el) => {
          const ph = el.querySelector('.el-select__placeholder');
          return ph && norm(ph.textContent) === norm(${JSON.stringify(finder.value)});
        });
        if (select) host = select.querySelector('.el-select__wrapper') || select;
        if (!host) {
          const input = Array.from(scope.querySelectorAll('input')).filter(vis)
            .find((node) => node.getAttribute('placeholder') === ${JSON.stringify(finder.value)});
          host = input ? input.closest('.el-select__wrapper') || input.closest('.el-select') || input : null;
        }
      } else {
        const item = Array.from(scope.querySelectorAll('.el-form-item')).filter(vis).find((node) => {
          const labelEl = node.querySelector('.el-form-item__label');
          return norm(labelEl ? labelEl.textContent : '').includes(norm(${JSON.stringify(finder.value)}));
        });
        host = item ? (item.querySelector('.el-select__wrapper') || item.querySelector('.el-select')) : null;
      }
      if (!host) return 'missing';
      host.scrollIntoView({ block: 'center', inline: 'center' });
      host.click();
      return 'opened';
    })()`,
    { label: `open select ${finder.value}` },
  )
  if (opened !== 'opened') throw new Error(`打开下拉失败（${opened}）："${finder.value}"`)
  await page.waitFor(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      return Array.from(document.querySelectorAll('.el-select-dropdown__item')).filter(vis)
        .some((el) => norm(el.textContent) === norm(${JSON.stringify(optionText)}));
    })()`,
    { label: `option "${optionText}"` },
  )
  const picked = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const target = Array.from(document.querySelectorAll('.el-select-dropdown__item')).filter(vis)
        .find((el) => norm(el.textContent) === norm(${JSON.stringify(optionText)}));
      if (!target) return 'missing';
      target.scrollIntoView({ block: 'center', inline: 'center' });
      target.click();
      return 'clicked';
    })()`,
  )
  if (picked !== 'clicked') throw new Error(`选择下拉项失败（${picked}）："${optionText}"`)
}

/** 点击可见的复选框 / 单选框标签 */
async function checkByText(page, labelText, { within = null } = {}) {
  const result = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const scope = ${scopeExpr(within)};
      if (!scope) return 'no-scope';
      const target = Array.from(scope.querySelectorAll('.el-checkbox, .el-radio')).filter(vis)
        .find((el) => norm(el.textContent).includes(norm(${JSON.stringify(labelText)})));
      if (!target) return 'missing';
      target.scrollIntoView({ block: 'center', inline: 'center' });
      target.click();
      return 'clicked';
    })()`,
    { label: `check "${labelText}"` },
  )
  if (result !== 'clicked') throw new Error(`勾选失败（${result}）："${labelText}"`)
}

/** 等出现可见弹窗（.el-dialog / .el-drawer / .el-message-box） */
async function waitVisible(page, selector, { includes = null } = {}) {
  await page.waitFor(
    `(() => {
      const vis = ${VIS};
      const scope = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).filter(vis).pop();
      if (!scope) return false;
      if (${JSON.stringify(includes)} === null) return true;
      return (scope.innerText || '').includes(${JSON.stringify(includes)});
    })()`,
    { label: `visible ${selector}${includes ? ` including ${includes}` : ''}` },
  )
}

/** 指定选择器当前是否有可见元素（抽屉 / 弹窗关闭后仍留在 DOM 里） */
async function isVisible(page, selector) {
  return page.eval(
    `(() => { const vis = ${VIS}; return Array.from(document.querySelectorAll(${JSON.stringify(selector)})).some(vis) })()`,
  )
}

/** 确认 Element Plus 的 Popconfirm（zh-cn 文案：确定 / 取消），弹层挂在 body 上 */
async function answerPopconfirm(page, accept = true) {
  await page.waitFor(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      return Array.from(document.querySelectorAll('.el-popconfirm, .el-popover')).filter(vis)
        .some((el) => Array.from(el.querySelectorAll('button')).some((button) => norm(button.textContent) === '确定'));
    })()`,
    { label: 'popconfirm' },
  )
  const clicked = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const boxes = Array.from(document.querySelectorAll('.el-popconfirm, .el-popover')).filter(vis);
      const box = boxes.find((el) => Array.from(el.querySelectorAll('button')).some((button) => norm(button.textContent) === '确定')) || boxes.pop();
      if (!box) return 'missing';
      const wanted = ${JSON.stringify(accept ? '确定' : '取消')};
      const target = Array.from(box.querySelectorAll('button')).find((el) => norm(el.textContent) === wanted);
      if (!target) return 'missing';
      target.click();
      return 'clicked';
    })()`,
  )
  if (clicked !== 'clicked') throw new Error(`Popconfirm 操作失败（${clicked}）`)
}

/** 给可见的文件输入框挂一个内存文件（不写磁盘），并触发 change */
async function attachFile(page, selector, name, content) {
  const result = await page.eval(
    `(() => {
      const vis = ${VIS};
      const el = Array.from(document.querySelectorAll(${JSON.stringify(selector)})).filter(vis)[0];
      if (!el) return 'missing';
      if (el.disabled) return 'disabled';
      const data = new DataTransfer();
      data.items.add(new File([${JSON.stringify(content)}], ${JSON.stringify(name)}, { type: 'text/plain' }));
      el.files = data.files;
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return 'attached';
    })()`,
    { label: `attach file ${name}` },
  )
  if (result !== 'attached') throw new Error(`附件选择失败（${result}）：${selector}`)
}

/** 确认 Element Plus 的 MessageBox（zh-cn 文案：确定 / 取消） */
async function answerMessageBox(page, accept = true) {
  await waitVisible(page, '.el-message-box')
  const clicked = await page.eval(
    `(() => {
      const vis = ${VIS};
      const norm = ${NORM};
      const box = Array.from(document.querySelectorAll('.el-message-box')).filter(vis).pop();
      if (!box) return 'missing';
      const wanted = ${JSON.stringify(accept ? '确定' : '取消')};
      const target = Array.from(box.querySelectorAll('.el-message-box__btns button')).find((el) => {
        const label = norm(el.textContent);
        return label === wanted || (${accept} ? el.classList.contains('el-button--primary') : !el.classList.contains('el-button--primary'));
      });
      if (!target) return 'missing';
      target.click();
      return 'clicked';
    })()`,
  )
  if (clicked !== 'clicked') throw new Error(`MessageBox 操作失败（${clicked}）`)
}

/** 轮询直到条件为真（用于等待假后端收到请求） */
async function waitUntil(predicate, { timeout = 10000, interval = 100, label = 'condition' } = {}) {
  const started = Date.now()
  for (;;) {
    try {
      const value = await predicate()
      if (value) return value
    } catch {
      // 继续轮询
    }
    if (Date.now() - started > timeout) throw new Error(`等待超时（${timeout}ms）：${label}`)
    await new Promise((resolve) => setTimeout(resolve, interval))
  }
}

export {
  answerMessageBox,
  answerPopconfirm,
  attachFile,
  checkByText,
  chooseOption,
  click,
  clickRowAction,
  fillByLabel,
  fillPlaceholder,
  hasAction,
  hasRowAction,
  hasText,
  isVisible,
  rowTexts,
  text,
  waitUntil,
  waitVisible,
}
