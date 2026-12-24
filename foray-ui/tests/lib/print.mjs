/**
 * 真实打印回归辅助：Chrome Page.printToPDF 生成 PDF，再由 pdftotext 提取正文。
 * 只断言字节数会被空白页蒙混过关，因此回归必须落到可读正文。
 */
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

/** 是否保留证据由 FORAY_PRINT_EVIDENCE_DIR 控制（默认临时目录，测试结束清理） */
export async function printPdf(page, name) {
  const result = await page.conn.send(
    'Page.printToPDF',
    { printBackground: true, preferCSSPageSize: true },
    page.sessionId,
  )
  const bytes = Buffer.from(result.data, 'base64')
  const evidenceDir = process.env.FORAY_PRINT_EVIDENCE_DIR
  const dir = evidenceDir || mkdtempSync(join(tmpdir(), 'foray-print-'))
  if (evidenceDir) mkdirSync(dir, { recursive: true })
  const pdfPath = join(dir, `${name}.pdf`)
  const txtPath = join(dir, `${name}.txt`)
  writeFileSync(pdfPath, bytes)
  let text = ''
  try {
    text = execFileSync('pdftotext', ['-layout', pdfPath, '-'], { encoding: 'utf8' })
  } catch (error) {
    if (error && error.code === 'ENOENT') {
      throw new Error('真实打印断言需要 pdftotext（poppler-utils），请先安装')
    }
    throw error
  }
  writeFileSync(txtPath, text)
  if (!evidenceDir) rmSync(dir, { recursive: true, force: true })
  return { bytes: bytes.length, text, pdfPath, txtPath }
}
