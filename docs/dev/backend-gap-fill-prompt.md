# 前端功能缺口补齐 · 开发提示词

> 给新 agent 的任务书。仓库：`RyanZhangK/foray_oa`（master）。
> 目标：把「后端已有能力、前端没有入口」的六处缺口补齐。
> 这不是 bug 修复，是**规格漏做**——不要去找错误的实现，去找不存在的实现。

---

## 0. 先读这些，再动手

| 顺序 | 文件 | 用来干什么 |
|---|---|---|
| 1 | `foray-ui/src/styles/design-tokens.css` | 唯一设计真源。色相只表状态、4px 栅格、字级只有 11/12/13/15/17 五档 |
| 2 | `foray-ui/src/views/attendance/AttendanceView.vue` | 考勤页骨架，新弹窗要和它同一套交互节奏 |
| 3 | `foray-ui/src/views/procurement/ProcurementView.vue` | 采购状态流转范例（`submitProcurementApi` 那一串确认弹窗） |
| 4 | `foray-ui/src/api/request.ts` | `get/post/put/del` 的签名；**所有请求必须走它**，禁止裸 `axios` |
| 5 | `yudao-module-foray-attendance/.../leave/vo/` | 请假 VO 的真实字段 |

**硬约束（违反即返工）**

- 只改 `foray-ui/**`。**不动任何 Java 代码**——后端能力已经齐了，本次一行业务后端都不该变。
- 不加新依赖。`package.json` 保持不变。
- 所有新接口封装放 `foray-ui/src/api/` 对应文件里，不在 `.vue` 里手写 `get('/...')`。
- 中文文案，标点用全角。日期 `YYYY-MM-DD`，金额 `¥` 两位小数。
- 提交前必须过：`cd foray-ui && npm run typecheck && npm run lint`。这两条不过等于没做。

---

## 1. 要补的六处缺口

### 1.1 请假登记（最高优先级）

**现状**：`attendance.ts` 里有 `createLeaveApi`，但**全项目零调用**。`AttendanceSide.vue` 的注释写着「登记请假在别处（审批流 / 管理员）」——那个「别处」不存在。用户只能看别人请假，自己请不了。

**后端已有**：`POST /foray/attendance/leave`
```java
startDate  LocalDate  必填
endDate    LocalDate  可选，不传 = 当天；跨天由服务层展开成一天一行
leaveKind  Integer    必填 1 事假 / 2 病假 / 3 公假 / 4 其他
reason     String     可选，≤255
```

**要做的**：
- 在考勤页（`AttendanceView.vue` 所在页面）加「请假登记」入口，与打卡按钮同级
- 弹窗表单：日期区间（默认今天，`endDate` 可留空）、类型四选（用现有的 `LEAVE_KIND_LABEL`）、原因多行文本
- 提交成功后刷新侧栏请假列表，`ElMessage.success('请假已登记')`
- **跨天提示**：选了 3 天就明确告诉用户「将登记为 3 条日记录」，别让人以为存了一条区间

**验收**：登记一条跨天请假，侧栏对应日期能看到本人记录。

---

### 1.2 值日排班（仅管理员）

**现状**：`createDutyApi` 封了但零调用，`AttendanceSide.vue` 只能显示今天归谁，排不了班。

**后端已有**：`POST /foray/attendance/duty`、`DELETE /foray/attendance/duty/{id}`
```java
dutyDate  LocalDate  ┐ 二选一（都不传应报错，前端要自己校验）
weekday   Integer    ┘ 1=周一 … 7=周日（长期规则）
userIds   List<Long> 必填，1–50 人
remark    String     ≤255
```

**要做的**：
- 值日侧栏加「排班」入口，**按权限显示**：用 `src/stores/user.ts` 里已有的 `hasPermission(code)`，判断 `foray:attendance:duty:create`，没有就整个入口不渲染（不是置灰）
  - ⚠️ **`hasPermission` 有个坑**：它的实现是 `permissions.length === 0 || includes(code) || roles.includes('super_admin')`。**权限数组为空时直接返回 `true`**（宽松失败）。所以权限还没加载完的那一帧，普通成员也会看到管理员按钮，闪一下再消失。要么等 `userStore` 加载完成再渲染入口，要么在调用处补一句「已加载且非空」的判断。别假装没看见这个闪烁。
  - 另外 `foray:attendance:duty:delete` 是独立权限码，删除按钮要单独判，不要复用 create 的。
- 弹窗表单：二选一切换（具体某天 / 每周固定），人员多选（走 `getUserSimpleListApi`），备注
- 已排的值日行支持删除（`DELETE /foray/attendance/duty/{id}`，`id` 走 **path** 不是 query），二次确认

**注意**：`createDuty` 返回的是 `Integer`（本次写入的条数），不是 void。如果一次排 5 个人，返回可能是 5 或者按展开规则更多——前端按「操作成功」处理即可，别拿返回值当人数展示。

**一个副作用要知道**：`GET /duty/list?dutyDate=` 的回落逻辑是「当天没有日期行 → 回落到同星期的长期规则」。所以**删除某天的日期行后，如果该星期有长期规则，那天的值日会"复活"成规则里的人**。这不是 bug，但删除确认文案里最好说清楚。

**验收**：管理员能排班，普通成员看不到入口。长期规则排完后，对应星期的每一天都出现在侧栏。

---

### 1.3 发票上传与管理（采购详情页内）

**现状**：采购详情页**只读展示**已有发票，连 `upload` 的封装都没有。后端四个端点全在：`upload` / `update` / `delete` / `download`。

**后端签名**（注意 `upload` 是 multipart，**不能用 JSON body**）：
```
POST   /foray/procurement/invoice/upload    @ModelAttribute ProcurementInvoiceSaveVO + @RequestPart("file")
PUT    /foray/procurement/invoice/update    JSON body，不接收文件与 fileUrl
DELETE /foray/procurement/invoice/delete?id=
GET    /foray/procurement/invoice/download?id=
```
`ProcurementInvoiceSaveVO` 字段：`id`（改时必填）、`applicationId` 必填、`invoiceType`、`invoiceNo`、`invoiceDate`、`amount`、`remark`。

**权限边界**（后端已经写了，前端要按它藏按钮——权限码已逐个核实）：

| 操作 | 后端 `@PreAuthorize` |
|---|---|
| `upload` / `update` | `foray:procurement:invoice:create` |
| `delete` | `foray:procurement:invoice:delete` |
| `download` | `foray:procurement:invoice:query` **或** `foray:procurement:create` |
| `page` | `foray:procurement:invoice:query` |

注意两件事：① `upload` 和 `update` 共用 `:create` 权限，没有单独的 `:update`；② 下载端点**不返回 `fileUrl`**，服务端做归属校验后直接回字节流——所以前端下载必须走这个端点拿 blob，别想着拼直链。后端注释明确写了这一点。

**要做的**：
- `api/procurement.ts` 补四个函数。**这两个坑必须先处理，否则一定返工**：
  - **`upload` 是 multipart**，不能用 JSON body。用 `FormData` + `axios` 直传，或给 `request.ts` 加 `postForm`。
  - **`download` 要拿二进制**，但 `request.ts` 目前**完全不支持 `responseType: 'blob'`**，整个前端也没有任何下载先例。需要扩展 `request.ts`（加 `getBlob` 之类）并处理「后端返回错误时 body 其实是 JSON」这个经典问题——不处理的话用户会下到一个内容是 `{"code":401}` 的 `.pdf`。
- 采购详情页发票区加「上传发票」按钮（仅 `isEditableStatus` 且本人可操作时显示）
- 上传后刷新列表；每条发票加下载、删除
- 文件类型与大小做前端预校验（图片/pdf，≤10MB），超限直接拦，别等后端报错

**验收**：上传→列表出现→下载能打开→删除后消失。

---

### 1.4 公告正文阅读（新页面）

**现状**：概览页「战队动态」卡片只拉 3 条、**只显示标题、不可点击**。用户看得到有公告，点不开正文。

**后端已有**：`GET /system/notice/page`（yudao 自带，不是本仓模块）。前端 `overview.ts` 已封装 `getNoticePageApi`。注意 `status === 0` 才是已发布。

**这里的坑比前四个都深，先读完再动手**：

1. **`/system/notice/get` 是存在的**（`yudao-module-system/.../notice/NoticeController.java`），但 `page` 和 `get` **都要求 `system:notice:query`**——那是管理端权限。普通队员调 `page` 会 403，概览页会走 `failed('战队动态', reason)` 分支，**公告直接看不见**。
2. **所以 1.4 的第一件事是判断题，不是写页面**：
   - 如果 PM 接受「公告只给有权限的人看」→ 现状其实只是「少了个正文页」，补 `/notice/:id` 即可，权限照旧
   - 如果要求「全队都能看公告」→ 需要**后端新增一个只返回 `status=0` 的公共端点**（或给 `view` 权限）。这**超出了「只改 foray-ui」的约束**，必须停下来报告，不要自己去改 Java。
3. 已知 `my-page` 和 `get-unread-list` 在本后端**不存在**（404，`overview.ts:72-73` 有实测记录），别去试。
4. 正文是富文本，渲染时**必须做安全处理**。已核实：`package.json` 里**没有 dompurify**，全项目**没有任何 `v-html` 先例**，组件库没有安全封装。所以：
   - 首选不引入 `v-html`：用 `DOMParser` 解析后按标签白名单重建节点
   - 如果确实要 `dompurify`，那是新增依赖——**先停下来问**。不加依赖这条优先级高于进度
   - 无论如何禁止裸 `v-html` 直出
5. `status === 0` 才是已发布，草稿不能出现在前台

**先做的事**：把第 2 条的两个分支写成一句话问 PM/负责人，拿到答复再开工。这个判断决定要不要动后端。

**验收**：概览点公告能进正文；「查看全部」能翻页（若走公共端点分支，需先确认后端已提供）。

---

### 1.5 日程提醒（日程详情页内）

**现状**：`schedule.ts` 里只有类型定义 `reminders?: ScheduleReminderVO[]`，**没有任何 API 函数**。后端四个端点齐全。

**要做的**：日程详情页加「提醒」区，支持增删。

**后端真实签名**（已核实，`RequestMapping("/foray/schedule/reminder")`）：

| 端点 | 参数 | 权限 |
|---|---|---|
| `POST /create` | JSON：`scheduleId` 必填、`advanceMinutes` 必填 `0–43200`（0=准点，最多提前 30 天）、`enabled` 留空视为启用 | `foray:schedule:update` |
| `DELETE /delete` | query **`scheduleId` + `id` 两个都要传** | `foray:schedule:update` |
| `GET /get` | query `id` | `foray:schedule:query` |
| `GET /list` | query `scheduleId`，返回 `List`（**不是分页**） | `foray:schedule:query` |

三个坑：
1. **`DELETE /delete` 是双主键校验**（`scheduleId` + `id`），只传 `id` 会 400。这是后端故意防越权删他人提醒的，别想着绕过。
2. **删的是软删**（状态改为已取消，保留审计），所以删完再 `list` 可能还能看到——前端要按状态字段过滤，或确认后端 list 已排除。
3. `advanceMinutes` 单位是**分钟**不是小时，做 UI 时用「15 分钟 / 1 小时 / 1 天」这类预设下拉 + 自定义值，别让用户手填 43200。

**验收**：能给日程加一条提醒并删除；`list` 返回的是数组不是分页对象。

---

### 1.6 组织管理（人员 / 部门 / 角色）

**现状**：侧栏只有「日常」（概览、日程、考勤）和「行政」（采购）**两组，没有组织管理**。后端用户/部门/角色/岗位四个模块端点齐全（yudao 自带），前端只封装了两个只读小接口：`dept.ts` 的 `getDeptSimpleListApi`、`user.ts` 的 `getUserSimpleListApi`——都只用来给下拉框填选项。

**这里的权限分层很关键，别一刀切**：

| 接口 | 权限要求 | 谁能用 |
|---|---|---|
| `GET /system/dept/simple-list` | **无 `@PreAuthorize`** | 登录即用（只返回已开启部门） |
| `GET /system/user/simple-list` | 无 | 登录即用 |
| `GET /system/dept/list` | `system:dept:query` | 管理员 |
| `GET /system/user/page` | `system:user:query` | 管理员 |
| `GET /system/role/page` | `system:role:query` | 管理员 |

**所以要做成两层视图**：

**A 层·全员可见的组织架构（不需要新权限）**
- 新页面 `/org`，用 `simple-list` 拼部门树 + 按 `deptId` 拉 `getUserSimpleListApi(deptId)` 展示成员
- 只读：左树右人，点部门看成员昵称与岗位
- 这一层普通队员就能看，是「我想知道队里有哪些组、谁在哪个组」的刚需

**B 层·管理员的组织维护（要 `system:*:query`）**
- 用户管理：`/system/user/page` 列表（按 `deptId`、`roleId`、`status`、`username` 筛选），支持新建/编辑/停用/重置密码
- 部门管理：`/system/dept/list` 树形增删改（`create`/`update`/`delete`）
- 角色管理：`/system/role/page` 列表增删改
- B 层入口按权限隐藏，没有 `system:user:query` 就整个不渲染

**接口签名（已核实）**：
```
GET  /system/user/page?pageNo&pageSize&username&mobile&status&deptId&roleId
GET  /system/user/get?id=          PUT /system/user/update-password  PUT /system/user/update-status
POST /system/user/create           PUT /system/user/update          DELETE /system/user/delete?id=
GET  /system/dept/list?name&status GET /system/dept/get?id=
POST /system/dept/create           PUT /system/dept/update          DELETE /system/dept/delete?id=
GET  /system/role/page             POST /system/role/create  PUT /system/role/update  DELETE /system/role/delete?id=
```
`UserPageReqVO` 只有 `username` / `mobile` / `status` / `createTime` / `deptId` / `roleId` —— **没有昵称模糊搜索**，别自己发明参数名。

**坑**：
1. `dept/simple-list` 和 `dept/list` 返回的都是**平铺数组**，父子关系靠 `parentId` 自己拼树（`parentId === 0` 是根）。现有 `dept.ts` 注释已经写了这点。
2. `delete-list` 这类批量删端点存在，但**前端不需要全做**——先把单条删除跑通。
3. 角色里可能有 `super_admin`，**不要让前端允许删它**，后端会拦但界面上别给出这个动作。
4. 部门树删除要级联确认：后端会校验「有子部门/有用户不能删」，前端要在确认文案里说清楚，别让用户点了半天才发现删不掉。

**验收**：普通成员能在 `/org` 看到部门树与成员；管理员能看到维护入口并完成一次部门新建 + 用户改部门。

**侧栏要动**：`src/layout/ShellSidebar.vue` 里的 `groups` 是写死的数组，目前两组。加第三组：

```ts
{ label: '组织', items: [{ key: 'org', label: '组织', to: '/org', icon: '...' }] }
```

图标**不是从组件库取的**——`ShellSidebar.vue` 模板里是一串 `v-if / v-else-if` 硬编码的内联 SVG，最后 `v-else` 兜底成采购的箱子图标。所以新增组织入口时**必须真画一段 `<svg>` 并加一个 `v-else-if="item.icon === 'org'"` 分支**，否则会静默显示成采购的箱子，看着像 bug。

画的时候照现有风格：`viewBox="0 0 16 16"`、`fill="none"`、`stroke="currentColor"`、`stroke-width="1.3"`、`stroke-linecap="round"`。别引入图标依赖。

- **审批流**：请假/值日当前都是直接落库，不接 BPM。如果 PM 后来要求走审批，那是独立一轮，别在本轮顺手加。
- **`/week/settle`、`settlement-log`**：手动结算属于运维动作，前端暂不暴露。
- **不要改后端**：任何「后端这里应该……」的念头都记进 `docs/dev/frontend-gap-followup.md`，不要动手。**唯一的例外是 1.4 的公告权限分支**——那也要先报告拿到批准才能动，不是默许。
- **不要重构现有页面**：`OverviewView.vue` 已经 1300+ 行，只在必要处加点击跳转，别趁机拆组件。

---

## 3. 交付前自检

```bash
cd foray-ui
npm run typecheck    # 必须 0 error
npm run lint         # 必须 0 warning
npm run build:only   # 必须成功
```

- [ ] 六处缺口逐条对照验收标准，有截图或文字证据
- [ ] 新页面在 375px 宽下不横向滚动
- [ ] 所有空态、加载态、失败态都有文案（参考现有 `'本周考勤暂未取到'` 那种口径，别留白）
- [ ] 权限控制：无权限的入口**不渲染**，不显示为置灰按钮
- [ ] **用普通成员账号实测一遍**：`/org` 能看到部门树，但看不到用户/部门/角色的维护按钮
- [ ] 侧栏新图标是真画出来的 SVG，不是兜底的采购箱子
- [ ] `git diff --stat` 里没有 `*.java`、没有 `package.json`、没有 `package-lock.json`

---

## 4. 分支与提交

```
git checkout -b feat/frontend-gap-fill
git commit -m "feat(foray-ui): 补齐请假登记、值日排班、发票管理、公告阅读、日程提醒与组织管理"
```

**只推分支，不开 PR、不合 master**——等 review。

> 踩过的坑：master 有分支保护（strict），且两个 workflow 都有 paths 过滤，只改 `foray-ui/**` 时后端 workflow 会自动跳过，这是正常的，别去改 CI 配置。