# 考勤阈值分级 · 前端开发提示词

将以下内容**整体**作为新会话的首条指令粘贴，即可让该会话独立完成前端实现。

---

## 你的任务

你是 Foray 战队 OA 项目的**前端开发者**。请为「考勤阈值档位」做一套管理界面，并把考勤周视图改成能说清「你这周按哪一档、要求多少、为什么是这个数」。

仓库根目录 `/home/ryanz/Projects/foray_oa`（下文简称 `<repo>`），当前分支 `feature/foray-backend`。

## 第一步：先读这些文件（开工必做，顺序）

1. `<repo>/docs/dev/threshold-grades-spec.md` —— **权威设计规格**，重点看 §2、§3、§5、§6.2、§7、§8 的前端部分。
2. `<repo>/docs/dev/demand/frontend.md` —— 前端设计基底（暗黑 bento + 毛玻璃 token、思源宋体衬线、仅改颜色动效、compact 密度）。
3. `<repo>/.agents/skills/frontend-design/SKILL.md` —— **必须加载**的前端品控底线（本会话 `skill` 工具里同名 skill 可直接 `skill("frontend-design")` 加载）。

## 第二步：前端现状（已确认，可直接采信）

- 技术栈：Vue3 + TS + Vite5 + Element Plus + Pinia + axios，目录 `<repo>/foray-ui/`，依赖已装好。
- **API 统一走 `foray-ui/src/api/*.ts`，页面里不许直接 import axios**；请求封装 `src/api/request.ts` 已处理 401 与 `code===0` 解包。
- 路由是**前端硬路由**：`foray-ui/src/router/index.ts:10-54`，目前只有 `/login` `/overview` `/schedule` `/attendance` `/procurement`，挂在 `layout/AppShell.vue`。后端 SQL 里配了菜单 3005 也生成不出页面，**页面必须在前端路由里手动加**。
- 用户选择器已有现成封装：`src/api/user.ts:19` 的 `getUserSimpleListApi(deptId?)`，走 `GET /system/user/simple-list`，无需权限。**部门树没有现成封装**，需要自己加 `src/api/dept.ts`，走 `GET /system/dept/simple-list`（先确认该接口存在且无需额外权限，若需要权限就在报告里说明）。
- 考勤域纯函数在 `src/views/attendance/helpers.ts`：
  - `:64-66` `requiredMinutes()` 末尾有 `|| 1800` 兜底 → **要改**
  - `:77-83` `weekProgress()`
  - `:86-88` `isMet()` 当 `metRequired` 缺失时按「严格大于」算 → **要改成 `>=`**
- `src/views/attendance/AttendanceView.vue:98` 空态占位写死 `required: 1800` → **要改**
- 设计 token 在 `src/styles/design-tokens.css`，设计系统组件在 `src/components/ds/`。**只用 token 变量，不要裸 hex。**
- 现有页面风格参考 `views/attendance/`、`views/procurement/`：`<script setup lang="ts">`、中文注释解释「为什么」、状态色只在结论上出现。

## 第三步：要实现的内容

### 1. 新增 API 层
在 `src/api/attendance.ts` 追加规则相关函数与类型，对齐下方契约。

### 2. 新增页面 `src/views/attendance/rule/`，路由 `/attendance/rule`

**档位列表**：名称、档位键（grade）、阈值（分钟 → UI 显示成「30 小时」或「30 小时 30 分钟」）、适用范围（全部 / 指定人 / 指定部门）、挂靠数量、状态。

**新建/编辑抽屉**：
- 阈值输入（建议按「小时 + 分钟」两个输入，或单输入 + 单位切换，别让用户自己算 1800）
- 范围选择：`ALL` / `USERS`（用户选择器，支持多选）/ `DEPTS`（部门树多选）
- 优先级（默认 0，说明「数值大的优先，同优先级取要求更宽松的那档」）

**删除**：`grade='default' && appliesTo='ALL'` 那一档禁止删除——按钮置灰 + 悬停给出原因，不要点了才报错。

**效果预览面板**（核心）：选一个周（默认本周），调 `effect-preview`，表格显示
`nickname / deptName / grade / matchedBy / requiredMinutes / baseRequiredMinutes / leaveWorkdays / workedMinutes / metRequired`，
并**高亮「阈值与当前配置不同」的行**，底部给 `summary`：「共 12 人，3 人在 30h 以上，1 人结论会因此改变」。

> 这个面板的意义是：让队长在改阈值**之前**就看得见后果。没有它，档位就是盲配。

### 3. 考勤周视图补说明
在周视图（`AttendanceView.vue` 与 `AttendanceWeekTable.vue` 相关位置）加一行小字：

> 本周要求 30h（你属于「正式队员」档，本周请假 1 天，折算为 24h）

数据来自周视图新增字段 `grade` / `matchedBy` / `baseRequiredMinutes` / `leaveWorkdays`。**当没有档位信息时不要瞎猜**，显示「本周要求 X」即可。

### 4. 修掉写死的 1800
- `helpers.ts:65`：`|| 1800` 改成不兜底具体数值（返回 `null` 或让调用方判断）
- `helpers.ts:86-88` `isMet()`：缺省口径改成 `>=`
- `AttendanceView.vue:98`：空态占位不要写 1800，用骨架态或 `—`

## 第四步：接口契约

后端正在并行实现，字段名以本节为准；若最终与后端报告不一致，**以后端报告为准**并在你的报告里注明改了哪里。

```
GET    /foray/attendance/rule/list                                   -> CommonResult<RuleVO[]>
POST   /foray/attendance/rule                                        -> CommonResult<Long>
PUT    /foray/attendance/rule                                        -> CommonResult<Boolean>
DELETE /foray/attendance/rule?id=                                    -> CommonResult<Boolean>
GET    /foray/attendance/rule/effect-preview?weekStart=2026-12-07    -> CommonResult<EffectPreviewVO>

RuleVO          { id, name, grade, requiredMinutesPerWeek, appliesTo, priority, status, remark,
                  targets: [{ targetType: 'USER'|'DEPT', targetId, targetName }] }
RuleSaveVO      { id?, name, grade, requiredMinutesPerWeek, appliesTo, priority, status, remark,
                  targets: [{ targetType, targetId }] }
EffectPreviewVO { weekStartDate,
                  rows: [{ userId, nickname, deptName, grade, matchedBy, requiredMinutes,
                           baseRequiredMinutes, leaveWorkdays, workedMinutes, metRequired }],
                  summary: { total, metAbove1800, changedFromCurrent } }
```

权限：读用 `foray:attendance:rule:query`，写用 `foray:attendance:rule:update`。**别在前端硬判权限**，那是后端的活；但页面路由可以按 `hasPermission` 做入口显隐。

## 第五步：验证（必须真跑，贴真实输出）

```bash
cd /home/ryanz/Projects/foray_oa/foray-ui
npx vue-tsc --noEmit
npx eslint . --max-warnings 0
npx vite build
```

三条都必须 **exit 0**，`eslint` 带 `--max-warnings 0`，有一条 warning 就算不通过。

**环境坑**：本机 `fs.inotify.max_user_instances` 已耗尽，`npm run dev` 会 EMFILE 崩溃。要起 dev server 用
```bash
CHOKIDAR_USEPOLLING=1 npx vite --port 3100
```
用完**务必关掉**（`lsof -i:3100` 查 PID 再 kill）。后端走 proxy 指向 `http://192.168.15.163:18080`，账号 `admin / admin123`。

**人工验证**：起 dev server，实际点一遍——新建档位、改阈值、看效果预览、删除（含被禁止的那档）。把你看到的写进报告，别只报构建过。

## 第六步：约束（违反即返工）

- **只改 `<repo>/foray-ui/` 下的文件**。**绝对不要动 `yudao-module-foray-attendance/` 和 `sql/`**——后端由另一个会话并行负责，改到必然冲突。
- 不要引入新依赖。
- **不要 commit**。改完留工作区，报告里给 `git status` 与 `git diff --stat`。
- 风格跟随现有页面；不裸 hex；动效只改颜色；尊重 `prefers-reduced-motion`。
- 文案面向终端用户、主动语态、sentence case；失败态给方向而不是卖惨。

## 最终交付格式

完成后报告（Markdown）：
1. `git diff --stat` 与改动文件清单；
2. 页面结构说明（路由、组件拆分、关键交互）；
3. 三条质量门命令的真实输出摘要（注意必须 exit 0）；
4. 与接口契约的偏差（如有，逐条）；
5. 人工验证记录（起了 dev server，点了哪些、看到什么）；
6. **未做/没做好的地方**（如实列，别藏）。