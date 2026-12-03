# t7 交付说明：procurement 模块页（单据流）

交付日期：2026-12-03　任务：t7　工程师：ui-engineer

这篇写给下一位接手采购页的人：先说"这一页解决什么问题"，再说和后端逐字段的对应关系、mock 的口径、验过的项目，最后如实列出已知偏差。

---

## 1. 三个问题 → 三种形态

| 使用场景 | 界面 | 文件 |
| --- | --- | --- |
| 「我这周要买什么、谁批、批到哪」 | 单据列表（默认） | `src/views/procurement/ProcurementList.vue` |
| 「这一类单都堆在哪一步」 | 状态看板（草稿 → 审批中 → 已通过 → 已采购/已关闭） | `ProcurementBoard.vue` |
| 「这张单凭什么被驳回、钱花在哪些明细上」 | 详情抽屉 560px（抬头 / 明细 / 发票 / 审批轨迹） | `ProcurementDetail.vue` |
| 「我要发一张单」 | 新建表单抽屉 640px（明细行 + 实时合计 + 预估单号） | `ProcurementCreate.vue` |

页面壳在 `ProcurementView.vue`：页头（标题 + 一句话说明 + 演示提示 + 分段控件 + 新建按钮）、三格概览（在途 / 待我改 / 已通过及以后）、状态筛选、列表/看板切换、页脚口径说明。

**不做报销**：页面上没有任何与报销相关的入口、字段或文案（合同要求）。

截图见 `docs/screenshots-t7/`：

- `01-list-1440.png` / `02-board-1440.png` / `03-detail-invoice-1440.png` / `04-detail-rejected-1440.png` / `05-create-1440.png`
- `06-list-1280.png` / `07-board-768.png` / `08-board-390.png` / `09-list-390.png`

---

## 2. 合同对照

| 合同要求 | 落点 | 说明 |
| --- | --- | --- |
| 路线 `/procurement` | `src/router/index.ts` | 已存在的路由，本轮只换页面实现 |
| 单据号「季节-分类缩写-流水」 | `src/api/procurement-rules.ts` | `formatApplicationNo('2027赛季','标准件',1)` → `2027-BZJ-0001`；`seasonPart` 兼容「2026 赛季」「2026-赛季」；流水 4 位补零 |
| category1 七分类 | `procurement-rules.ts` `PROCUREMENT_CATEGORIES` | 电机 DJ / 标准件 BZJ / 加工件 JGJ / 电子元器件 DZ / 线材接插件 XC / 工具耗材 GJ / 其他 QT；未知分类回落 `QT`（与后端 `FALLBACK_ABBR` 一致） |
| total_amount 服务端汇总 | 页面只展示，不做本地"覆盖式"计算 | 列表/看板/详情一律显示 `record.totalAmount`；详情里另算一次明细和，仅用于发现不一致（差值 > 0.005 时提示） |
| business_status 0–7 | `src/api/procurement.ts` + `src/components/ds/status.ts` `procurementToneOf` | 0 草稿 中性 / 1 已提交 蓝 / 2 审批中 蓝 / 3 已通过 绿 / 4 已驳回 红 / 5 已取消 中性 / 6 已采购 绿 / 7 已关闭 中性 |
| 明细 item | `ProcurementDetail` 明细表、`ProcurementCreate` 明细编辑器 | 品名 / 规格 / 数量 / 单位 / 单价 / 金额；保存时 `sort` 从 1 编 |
| 发票 invoice | `ProcurementDetail` 发票段 | 类型 / 号码 / 日期 / 金额 / 文件名；空态按状态分句（"登记采购之后才需要上传发票"） |
| 状态标签系统色 | `DsStatusTag` | 颜色只来自 `TONE_*_VAR`，不裸写色值 |
| 金额右对齐 + 等宽 | `DsDataGrid` 数值列 + `.plist__amount` | 实测 `font-variant-numeric: lining-nums tabular-nums`，`text-align: right` |
| 审批轨迹占位 | `ProcurementDetail` 审批轨迹段 | mock 轨迹 + 脚注「审批轨迹先按占位显示，流程引擎接上后换成真实记录」 |
| 新建表单 mock 提交 | `ProcurementCreate` → `ProcurementView#onCreateSubmit` | 演示模式下本地插一条并按状态流转，提示"演示数据：只在本地更新，没有写进数据库" |

### 动作与二次确认（`helpers.ts#actionsOf`）

| 状态 | 可用动作 |
| --- | --- |
| 0 草稿 | 编辑草稿、提交审批 |
| 4 已驳回 | 修改后重新提交 |
| 1 已提交 / 2 审批中 | 撤回申请（确认后到 5 已取消） |
| 3 已通过 | 登记采购、关闭单据 |
| 6 已采购 | 关闭单据 |
| 5 / 7 | 无（终态） |

接口：`submitProcurementApi` / `cancelProcurementApi` / `purchaseProcurementApi` / `closeProcurementApi` / `createProcurementApi` / `updateProcurementApi`，路径与 `ProcurementApplicationController` 一致（`/foray/procurement/application/*`）。

---

## 3. 和后端的字段对齐（有两处做了"宽容"）

| 前端类型 | 后端 RespVO | 处理 |
| --- | --- | --- |
| `ProcurementApplicationVO.invoices?: ProcurementInvoiceVO[]` | 后端 RespVO 不带 invoices，发票在独立接口 | 详情抽屉优先用单据自带的 `invoices`；为空时显示空态。接真接口后建议在 View 里再调 `getProcurementInvoicePageApi(id)` 合并 |
| `ProcurementInvoiceVO.invoiceDate` | `LocalDate`（形如 `2026-12-02`） | `invoiceDateText()` 同时兼容日期串与日期时间串；mock 一开始用了 datetime 串导致显示「—」，已改回纯日期 |
| `totalAmount: number \| string` | `BigDecimal`（序列化为数字） | `totalOf()` 统一转 number，金额展示统一走 `formatAmount` |
| `reason` | 终结原因（驳回/取消/关闭） | 列表里不塞长句（表格是单行），状态列给「改了再提」，完整原因在详情 |

---

## 4. mock 口径（`src/mock/procurement.ts`）

- 8 条单：`2027-JGJ-0007` 审批中 / `2027-DZ-0005` 已驳回 / `2027-GJ-0012` 已采购（带 1 张电子发票）/ `2027-JGJ-0008` 草稿 / `2027-DJ-0003` 已通过 / `2027-BZJ-0021` 已提交 / `2027-XC-0009` 已关闭 / `2027-QT-0002` 已取消。
- 时间全部相对今天（`daysAgo()`），所以"已等 N 天"永远说得通。
- `mockApprovalTrails`：按单据 id 给 1–5 步轨迹（已提交 / 待处理 / 已同意 / 已驳回 / 已完成 / 已撤回）。
- 单据号、分类缩写、合计都由 `item()` 工厂与 `totalOf()` 生成，不手写汇总值——改明细不会让合计对不上。
- 新建表单的预估流水从现有单据里取同季节同分类的最大值 +1（`nextSeqFrom`），实测 `2027赛季 + 标准件` → `2027-BZJ-0022`；`2026 赛季 + 电子元器件` → `2026-DZ-0001`。

---

## 5. 验证（CDP，headless Chrome，1440 / 1280 / 768 / 390）

| 项 | 结果 |
| --- | --- |
| 横向滚动 | 1440 / 1280 / 768 / 390 四档 `scrollWidth === clientWidth` |
| 列表行高 | 8 行全部 44px（`--density-row-height`），表头 36px |
| 金额列 | `font-variant-numeric: lining-nums tabular-nums`、`text-align: right` |
| 状态色 | 驳回 `rgb(255,107,98)` on `rgb(73,36,36)`、审批中 `rgb(77,163,255)`、草稿/关闭走中性 |
| 看板栏数 | 1440 四栏（270.5px × 4）；768 两栏；390 两栏（紧凑卡） |
| 详情抽屉 | 560px；段落「下一步 / 抬头 / 明细 / 发票 / 审批轨迹」齐全；草稿给「编辑草稿 / 提交审批」，已驳回给「修改后重新提交」，已采购给「关闭单据」 |
| 发票行 | `0253-2027-000187 电子发票 · 12月2日 · 电子发票-焊锡丝.pdf ¥342.00` |
| 新建校验 | 空表单提交报「第 1 行：品名不能空。」，不发起请求 |
| 新建合计 | 两行（12×45.5 + 200×0.35）→ 「¥616.00」 |
| 新建提交 | 提示「已提交，组长会收到审批提醒。」，看板新增 `2026-BZJ-0022 ¥616.00 已提交` |
| 分类下拉 | 七项，带缩写：电机（DJ）…其他（QT） |
| 构建 | `npx vue-tsc --noEmit`、`npx eslint . --max-warnings 0`、`npx prettier --check`、`npm run build` 全过 |

手机形态（390）：

- 列表改成一行一张的单据清单（单号 / 状态 / 合计 / 发起人 · 等待 / 时间），行高不小于 44px，不横向滚动；
- 看板保留两栏（2×160px），卡片内部改一列，栏头的金额汇总与提示在手机上隐藏，靠卡片本身说清。

---

## 6. 已知偏差（如实列出）

1. **审批轨迹是占位数据**：后端流程引擎未接，详情里的轨迹来自 `mockApprovalTrails`，段尾有脚注说明。
2. **发票只有 mock 一条**，没有上传/下载交互（后端已有 `upload` / `download`，本轮不做）。
3. **演示模式下新建/改状态只在内存里生效**：刷新回到初始 8 条；接真接口后走 `createProcurementApi` 等，错误文案统一为「X失败：<原因>。改好后重新试一次。」。
4. **列表没有虚拟滚动**：一页 20 条（后端分页），量级不需要；真接口下一页一换。
5. **分类缩写是对着后端 `ForayProcurementCategoryEnum` 抄的**，如果后端改了缩写，前端 `procurement-rules.ts` 要同步（否则预估单号的分类段会错）。
6. **单据号里的季节段**按后端规则去掉「赛季」两字；如果后端允许自由文本季节（如「2027 春」），前端预估号会是 `2027 春-BZJ-0001`（真号仍以服务端为准）。
7. **审批中 / 已通过的"等多久"**用的是 `createTime`（列表接口没给"提交时间"），草稿单显示「未提交」不显示时长。

---

## 7. 本轮顺手修掉的 t6 返工（captain 验收意见）

| # | 意见 | 处置 |
| --- | --- | --- |
| 1 | 进度条跑出网格 | `.grid__cell--bar` 改为定宽 96px 的凹槽条（`surface-sunken` 底 + 圆角），不再 `justify-self` 拉满；合计行轨道 `width: 100%` |
| 2 | 右栏比左栏短一截 | 1440 两栏时右栏 `position: sticky`，请假与值日窗口一起放到两周（`leave-weeks="2"`） |
| 3 | 请假当天显示「未打卡」 | `dayStatusOf` 先判请假；时长单元 `spanText()` 在请假时显示「请假」 |
| 4 | 「周日 23:59 结算」重复四遍 | 只保留周表页脚与「工时怎么算」第 4 条两处；打卡卡页脚改为「现在 HH:mm · 今天记下的时长，会在下一次周结算时算进去。」 |