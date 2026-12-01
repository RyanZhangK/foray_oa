# 最终交付

本次改版把「按功能分页、按角色分菜单」的旧结构，收敛成「一套页面 + 服务端决定可见性」的应用外壳。
本文是六项交付的落点，其余细节见同目录四份调研。

| 交付 | 位置 |
| --- | --- |
| 1. 新页面结构与旧功能迁移对照 | 本文 §1 |
| 2. 角色、卡片可见性与操作权限矩阵 | 本文 §2、由 `web/src/portal/nav.ts` 与 `ForayMenuCatalog.java` 双份镜像，`tests/test_group_scope.py` 逐条断言 |
| 3. 信息提示等级与典型交互 | 本文 §3 |
| 4. 已接通 / 部分接通 / 待后端支持清单 | 本文 §4 |
| 5. 主要改动文件与构建、测试结果 | 本文 §5 |
| 6. 桌面与手机预览及遗留问题 | 本文 §6 |

## 1. 页面结构与旧功能迁移对照

一级导航只有两组：成员侧五个页面（`WORKSPACE`）与管理中心（`ADMIN`，仅授权角色可见）。
旧页面不再作为一级入口，但**没有被删掉的业务能力**——它们要么并进新页面的某个分区，要么降级为钻取路由。

| 改版前（一级入口） | 改版后 | 迁移方式 | 状态 |
| --- | --- | --- | --- |
| `/` 工作台（固定面板） | `/` 工作台（自由卡片） | 面板数据源保留，交互改为卡片增删排序 + 按角色默认布局 | 已接通 |
| `/overview` 总览 | 并入 `/` 工作台「团队概览」卡片 | 聚合接口 `GET /foray/overview/summary` 未改口径，作为卡片数据源 | 已接通（卡片内） |
| `/tasks` 事项 | 钻取路由 `/tasks`（卡片、工作台待办可跳） | 列表与新建/删除/审批直达全部保留；一级入口让位给工作台 | 已接通（非一级） |
| `/projects` 项目 | 钻取路由 `/projects` | 同上 | 已接通（非一级） |
| `/procurement` 物资采购 | `/procurement` 采购 | 重写：分页筛选、审批时间线、发票分区 | 已接通 / 发票见 §4 |
| `/schedule` 日程 | `/schedule` 日程 | 重写：日期切换、倒计时、组织日程发布预览、同步状态 | 部分接通（同步见 §4） |
| `/attendance` 考勤 | `/attendance` 考勤 | 重写：热力图、排行榜、单日明细；保留打卡与周视图 | 已接通 / 扩展见 §4 |
| `/quality` 数据质量 | 并入 `/admin` 操作审计分区；旧路径 `/quality` 重定向 | 质量清单接口 `GET /foray/migration/quality` 仍是数据源 | 已接通（管理中心内） |
| （无） | `/settings` 设置 | 新增：账号 / 个性化 / 安全三区 | 账号已接通，其余见 §4 |
| （无） | `/admin` 管理中心 | 新增：组织与成员 / 角色与权限 / 审批配置 / 通知发布 / 操作审计 | 见 §4 |

**旧链接不会 404**：`/overview` → `/`，`/quality` → `/admin?tab=audit`，由 `nav.ts` 的 `REDIRECTS` 在 `hashchange` 收敛点统一改写。

## 2. 角色、卡片可见性与操作权限矩阵

### 2.1 页面可见性

| 页面 | 访客 GUEST | 队员 MEMBER | 组长 LEADER | 维护员 MAINTAINER | 站长 ADMIN |
| --- | --- | --- | --- | --- | --- |
| `/` 工作台 | ✓ | ✓ | ✓ | ✓ | ✓ |
| `/procurement` 采购 | — | ✓ | ✓ | ✓ | ✓ |
| `/schedule` 日程 | ✓ | ✓ | ✓ | ✓ | ✓ |
| `/attendance` 考勤 | — | ✓ | ✓ | ✓ | ✓ |
| `/settings` 设置 | — | ✓ | ✓ | ✓ | ✓ |
| `/admin` 管理中心 | — | — | ✓ | ✓ | ✓ |

规则在服务端 `ForayMenuCatalog.visibleMenus(role, groups)`：站长全量；组长/维护员取 `LEADER_MENUS`；
队员取 `MEMBER_MENUS`；访客或**没有任何组的成员**降为 `GUEST_MENUS`（还没分组的实习生看不到业务数据）。
前端只渲染 `GET /foray/me/groups` 返回的 `menus`，不做二次推断；直接敲地址进无权页面会渲染无权空态且不发业务请求。

### 2.2 数据范围

| 角色 | 可读 | 可写 | 可审批 |
| --- | --- | --- | --- |
| 站长 ADMIN | 全部组 | 全部组 | ✓ |
| 维护员 MAINTAINER | 全部组 | 本组 | ✗（可录不可批） |
| 组长 LEADER | 本组 + 公共 | 本组 | ✓ 采购批复、事项验收 |
| 队员 MEMBER | 本组 + 公共 | 本组内自己的记录 | ✗ |
| 访客 GUEST | 公共 | ✗ | ✗ |

`ForayRoleEnum.canViewAllGroups()` 与 `canWriteAllGroups()` 是两个方法：维护员跨组**只读**，
跨组写只有站长。所有写接口在服务层用 `ForayDataScopeHelper.requireDeptWritable` / `requireDeptApproval` 复核，
前端藏按钮只是减少误点。

### 2.3 工作台卡片可见性

卡片分三类：**无权限不进目录**、**有权限无数据显空态**、**有权限有数据正常渲染**。

| 卡片 | 进目录的条件 | 数据来源 |
| --- | --- | --- |
| 我的待办 | 全部角色 | `GET /foray/workbench/summary` 的 `todos[]` |
| 逾期与临期 | 全部角色 | 同上，`overdueCount` / `dueSoonCount` |
| 下一个截止 | 全部角色 | 同上，`nextDueTime` |
| 本周工时 | 全部角色 | `GET /foray/attendance/my-week` |
| 考勤打卡 | 全部角色 | `GET /foray/attendance/open` |
| 近期日程 | 全部角色 | `GET /foray/schedule/page` |
| 里程碑倒计时 | 全部角色 | `GET /foray/milestone/page` |
| 我的项目 | 全部角色 | `GET /foray/project/page` |
| 待批复采购 | 有 `foray:procurement:approve`（组长及以上） | `GET /foray/procurement/page?approvePending=true` |
| 采购进度 | 全部角色 | `GET /foray/procurement/page` |
| 团队概览 | 有 `/admin` 菜单（组长及以上） | `GET /foray/overview/summary`（按可见组聚合） |
| 数据质量提醒 | 有 `foray:migration:query`（维护员及以上） | `GET /foray/migration/quality` |
| 通知 | 全部角色 | `GET /foray/notice/my-page`（接口见 §4） |

权限变化后前端会重新拉 `/me/groups` 并**重校验已保存布局**：移除失权卡片、保留其余顺序、新授权卡片只进可选目录，
不擅自插进用户排好的布局。

### 2.4 工作台卡片宽度档位

栅格是 12 列基数（与 `01-product.md` 的桌面网格口径一致），每张卡按档位占列。
**面积即信息量**：列表类卡片放大后真的多取几行，不是放大一块空白。

| 档位 | 占列 | 界面说法 | 默认给谁 | 一次显示几行 |
| --- | --- | --- | --- | --- |
| `sm` | 4 / 12 | 小 | 下一个截止、本周工时、考勤打卡、里程碑倒计时、通知 | 3 |
| `md` | 6 / 12 | 中 | 我的待办、逾期与临期、待批复采购、采购进度、近期日程、数据质量提醒、我的项目 | 4 |
| `lg` | 8 / 12 | 宽 | 无默认（留给用户自己放宽） | 6 |
| `xl` | 12 / 12 | 通栏 | 团队概览 | 8 |

默认值按「相邻两张能拼成一行」挑：12 列下 `6 + 6`、`4 + 8`、`4 + 4 + 4` 都能铺满，
所以大多数角色的默认布局不会出现行尾空列；用户自己调乱之后出现空列是格栅的正常结果。

- 调整入口在「卡片管理」抽屉：每张**已加入**的卡右侧一排四档按钮，`Tab` 可达、`aria-pressed` 标明当前档位，不依赖鼠标拖拽把手。
- 档位与顺序一起存进同一份布局偏好（`version: 2`）；读旧版布局（只有 id + visible）时档位回落到该卡的默认值，不会因为缺字段丢整份布局。
- 行高不单独指定：同一行以最高的卡为准，短卡靠页脚 `margin-top` 把「查看全部」压到行底，多出来的空间落在正文与页脚之间。
- 响应式：≤1200px 收成 8 列（小与中都变半宽、宽与通栏占满）；≤900px 全部单列。**档位在小屏上一律失效**，宁可纵向变长也不横向裁切。

## 3. 信息提示等级与典型交互

| 等级 | 适用 | 形态 | 典型例子 | 反例 |
| --- | --- | --- | --- | --- |
| 一级 辅助说明 | 字段含义、统计口径、图例、缩写 | `el-tooltip`，**鼠标悬浮与键盘聚焦同内容**；移动端提供点按入口 | 排行榜表头的排序口径；热力图图例 | 把"怎么填这个字段"写成弹窗，打断填写 |
| 二级 普通状态 | 加载中、保存成功、筛选变化、无数据 | 组件旁 inline + 短暂 `ElMessage`（成功 2.4s 自动消失，不遮挡主要内容） | 保存成功后按钮旁"已保存" | 用 `ElMessage` 报告"权限失效"这种需要人行动的事 |
| 三级 需关注 | 临期、待审批、同步部分失败、考勤异常 | 卡片状态条 `.is-soon` / 徽标 `el-tag type="warning"` / 页面内 `el-alert type="warning"` + 明确下一步按钮 | 事项临期显示倒计时 + "去处理" | 只把行染成黄色，不说要做什么 |
| 四级 高风险 | 权限失效、提交失败、发布范围异常、不可恢复操作 | 持久 `el-alert type="error" :closable="false"`，或需确认的对话框（说明原因、影响范围、处理办法） | 删除项目确认；发布范围异常拦截 | 四级信息用 2 秒就消失的 toast |

统一约定：

- **状态变化在发生位置反馈**，文案必须回答「发生了什么、是否成功、下一步是什么」。
- Toast 只承载短暂结果；需要阅读、选择或确认的进抽屉/对话框；**不用弹窗展示普通提示**。
- 多条提示并存时按等级排序（四级 → 三级 → 二级），同 key 去重，避免重复轰炸。
- 高优先级状态变化配 `role="status"` / `aria-live="polite"` 的播报，不依赖视觉。
- 需要稍后处理的信息进通知中心（页头「通知」），不靠瞬时提示承载。

## 4. 接通状态清单

### 4.1 已接通（真实调用后端，本轮有回执）

- 登录（账号密码 + 飞书 mock 降级）、会话恢复、退出；页头资料走 `/system/user/profile/get`。
- 工作台：13 张卡片各自的数据源（`/workbench/summary`、`/overview/summary`、事项/采购/日程/考勤分页），卡片增删排序与偏好写入。
- 事项 / 项目 / 日程 / 采购 / 里程碑的分页、增删改；事项验收与采购批复（走 Flowable，办结回写业务表）。
- 采购：`approve-logs`（含 `operatorName` / `operateTime` / `resultText`）、三态筛选（`leaderApproval` 0/1/2 与 `approvePending`）、发票 `invoice/list|create|delete`（实测 `totalAmount: 180.50`）。
- 日程：按日期取数、倒计时、组织日程发布预览。
- 考勤：签到签退、本人周视图、组长团队周视图、值日、热力图 `heatmap`、排行榜 `rank`。
- 设置：账号资料、改密（`PUT /system/user/profile/update-password`，旧密码错回 `1002003005`）、个性化偏好 `GET/PUT /foray/preference`（落库 `stored: true`）。
- 管理中心：成员目录 `member/list`、通知发布与收件箱（`publish` 回执 `receiverCount: 20`）、操作审计 `audit/page` 与白名单恢复、数据质量与迁移报告。

### 4.2 部分接通（界面完成，能力有明确边界）

- **操作审计的恢复**：只有白名单动作可回滚；`notice.publish` 一类不可逆动作显示「不可恢复」，不提供假按钮。
- **通知的外部通道**：站内信视为已送达，飞书等外部通道列在 `pendingChannels` 里，界面照实显示「待送达」而不是「已发送」。
- **角色与权限**：矩阵只读展示真实权限码，编辑入口标注「实际以后端校验为准」；变更走操作审计。
- **审批配置**：只读展示两条 Flowable 流程（`foray_task_accept` / `foray_procure_approve`）。

### 4.3 待后端支持（界面列出接口需求，不给假按钮）

| 能力 | 缺的接口 | 语义 |
| --- | --- | --- |
| 会话管理 | `GET/DELETE /admin-api/system/session/*` | 查看登录设备、踢下线 |
| 成员写操作 | `PUT /foray/member/transfer` 等 | 转组、负责人交接、离开后待办归属重指派 |
| 角色与权限编辑 | 角色增改、授权变更 | 涉及权限码生成与缓存刷新 |
| 审批配置写操作 | 修改审批人 / 适用范围 | 涉及 BPMN 重新部署 |
| 日程重复规则 | 保存增加 `recurrence` | 表单暂不提供重复选项 |
| 日程终端推送与回执 | `sync-status` + 回执表 | **明确不做**（`plan.md` §9），本轮把「终端同步」列与整块待接通面板一并删掉，不在用户页面留无关缺口 |

## 5. 主要改动与验证

### 5.1 文件分布

| 范围 | 位置 | 说明 |
| --- | --- | --- |
| 应用外壳 | `web/src/App.vue`、`web/src/portal/nav.ts` | 6 个一级页 + 4 个钻取路由 + 旧路径软着陆；`pathOf()` 把 `?tab=` 从路径里剥掉 |
| 样式层 | `web/src/shared/styles/**` | 深色石墨蓝主题、原子排版类、`.panel` 单列 grid（`minmax(0, 1fr)`，见 §6） |
| 共享组件 | `web/src/shared/ui/**` | `PanelCard` / `EmptyState` / `NoticeDrawer` / `DeleteButton` / `tag.ts` / `useProcessDetail.ts` |
| 工作台 | `web/src/shared/ui/workbench/**` | 13 张卡片、`cards.ts` 元数据、`permissions.ts` 三态、`layout.ts` 布局与持久化 |
| 采购/日程/考勤 | `web/src/shared/ui/biz/**` | `ApproveTimeline` / `InvoiceDrawer` / `HeatmapGrid` / `AttendanceDayDrawer` / `RankBoard` |
| 设置与管理中心 | `web/src/shared/ui/admin/**` | 3 个设置分区 + 5 个管理分区 + `api.ts` / `roles.ts` / `groups.ts` |
| 后端 | `foray-server/**`、`foray-module-core/**` | 发票、通知、审计、偏好、成员目录、考勤热力图与排行；权限面 `FORAY_MENU_ACTIONS` |

### 5.2 构建与测试

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 前端契约测试 | `python3 -m pytest tests -q --ignore tests/test_repo_harness.py` | **390 passed** |
| 前端类型 | `cd web && npx vue-tsc --noEmit` | 无输出（0 错） |
| 前端构建 | `cd web && npx vite build` | `built in 7.39s`，仅 chunk>500kB 提示 |
| 后端构建 | `bash /tmp/build-foray.sh` | `BUILD SUCCESS` |
| 后端正则单测 | `mvn ... -pl foray-server -am test` | 43 个用例全绿（发票 12 / 偏好 8 / checksum 6 / 切流探针 7 等） |

### 5.3 真库回执

- 5 张新表建成：`foray_notice`、`foray_notice_receiver`、`foray_audit_log`、`foray_procurement_invoice`、`foray_user_preference`。
- 发票：`POST /foray/procurement/invoice/create` → `GET /invoice/list` 回执 `{"list":[{"amount":180.50,...}],"totalAmount":180.50,"count":1}`。
- 通知：发布回执 `{"noticeId":1,"receiverCount":20,"deliveredCount":20,"failedCount":0,"pendingChannels":["feishu"]}`。
- 偏好：`PUT /foray/preference` → `stored: true`。
- 权限收敛：组长 `POST /foray/notice/publish` → `{"code":403}`、`GET /foray/audit/page` → `{"code":403}`，同时 `member/list`、`notice/my-page` 仍 200。
- 总览口径：`procurement.pendingApproval` 与列表 `approvePending=true` 的 `total` 一致（都为 2）。

## 6. 预览与遗留问题

### 6.1 预览

- 桌面 1440×980：工作台（13 卡）、采购、日程、考勤、设置、管理中心（操作审计页签）。
- 手机 390×844：工作台、采购、日程、考勤——一级页单列堆叠，表格换卡片行，顶栏收成汉堡菜单。

### 6.2 本轮修掉的四个真问题

1. **深链 404**：`#/admin?tab=audit` 整串当路径查 `PAGES` 必然落空 → 新增 `pathOf()`，`/quality` 的重定向才是通的。
2. **管理中心越权**：非站长走完 `isActionAllowed` 会落到末尾 `return true`，拿到 `foray:admin:notice`、`foray:admin:audit` → 改为管理中心只放行 `org/role/approval` 只读动作。
3. **旧授权收不回来**：`assignRoleMenusKeepingExisting` 只增不减，改权限后重跑 seed 无效 → 增加 `managed` 范围回收，且只在自有菜单范围内回收。
4. **总览待批复恒 0**：`leader_approval IS NULL` 对 `BIT(1) NOT NULL` 永远命不中，且谓词写死表名撞了别名（`ERROR 1054`）被 `catch → 0` 吞掉 → 谓词改成可传别名，`count()` 失败日志级别升为 error。

### 6.3 遗留

- 采购表在 1280px 以下需要横向滚动（列宽合计 1068px）；这是「不裁切必需功能」的取舍，与 `plan.md` 的移动端口径一致。
- 工作台卡片布局按账号存偏好；换设备不跟随（偏好接口已接通，但「跨设备同步」要等服务端存储策略确定）。
- 审计页的「变更摘要」里 `空 → x` 表示该字段此前没有值。
- 混合档位后行尾会留空列（这是格栅的固有留白）。没有做「自动稠密填充」：那会把后面更小的卡提到空位里，用户看到的顺序就不再是 `Alt+↑/↓` 调过的顺序。
