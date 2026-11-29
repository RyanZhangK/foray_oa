# 阶段 1 收口：飞书 SSO + 组/角色口径 + Element Plus 白标

本文件记录阶段 1 剩下三块（飞书登录、部门角色数据权限、前端组件库换肤）的落地方式、
**实测回执**与**未联调项**。命令均可复制执行，凭据一律走环境变量。

---

## 1. 三件事各自解决什么

| 块 | 解决 | 不解决（划界） |
| --- | --- | --- |
| 飞书 SSO | 队员用飞书身份登进入，缺凭据时降级 mock 便于本机联调 | 不接管飞书通讯录同步（一次性拉取在阶段 4 迁移） |
| 组/角色口径 | 「组」决定数据范围（机械/硬件/电控/算法/运营），「角色」决定菜单可见性 | 不做字段级数据权限；不做审批流（阶段 2 起随 BPM 落地） |
| Element Plus 白标 | 组件库外观对齐零圆角 + 单一强调色的 Foray 口径 | 不做页面层改造（除一个示范页），样式不做主题切换 |

三者关系：SSO 负责「你是谁」，组/角色负责「你能看什么」，白标负责「长得对」。顺序不能倒过来。

---

## 2. 飞书 SSO：凭据驱动的插件

### 2.1 文件分工

| 文件 | 职责 |
| --- | --- |
| `framework/feishu/config/ForayFeishuProperties.java` | `foray.feishu.*` 配置绑定 + `isUsable()` / `missingKeys()` 诊断 |
| `framework/feishu/config/ForayFeishuConfiguration.java` | 装配客户端；缺凭据时打 WARN 但不阻断启动 |
| `framework/feishu/core/ForayFeishuClient.java` | 飞书开放平台 HTTP 调用（JDK HttpClient，无额外依赖） |
| `framework/feishu/core/ForayFeishuUserIdentity.java` | 身份模型（open_id / union_id / email / tenant_key）+ `mock()` 工厂 |
| `service/feishu/ForayFeishuAuthService(Impl).java` | 登录编排：换 code → 解析身份 → 绑定本系统用户 → 签发 yudao 令牌 |
| `controller/admin/feishu/ForayFeishuAuthController.java` | 三个 `@PermitAll` 入口 |

### 2.2 三个入口

| 方法 | 路径 | 作用 |
| --- | --- | --- |
| GET | `/admin-api/foray/feishu/authorize-url` | 下发布署地址 + state；缺凭据时直接给 mock 地址并带 `degradeReason` |
| POST | `/admin-api/foray/feishu/callback` | 用飞书回调的 `code` 换令牌 |
| GET | `/admin-api/foray/feishu/mock-authorize` | 本机联调：不连飞书，直接以 `foray.feishu.mock-user-id` 身份登录 |

三个地址都写进了 `application.yaml` 的 `yudao.security.permit-all-urls`：yudao 在
`RequestMappingHandlerMapping` 就绪前扫 `@PermitAll`，单体里会扫到空集，必须显式兜底。

### 2.3 身份绑定规则（不猜）

1. `mock` 身份 → 直接取 `foray.feishu.mock-user-id`；
2. 真实身份 → 按 **email 精确匹配** `system_users.mobile/email`（yudao 无 `getUserByEmail`，
   走 `getUserListAll()` 精确比对）；
3. 邮箱域不在 `foray.feishu.allowed-email-suffixes` 里 → 拒绝；
4. 匹配不到 → 抛错并提示「请在系统内为该邮箱建号」，**不按昵称猜**（旧门户曾按姓名猜，重名即错绑）。

令牌签发复用 yudao 的 `OAuth2TokenService#createAccessToken`，不自造 token，
因此 `/admin-api/system/**` 的鉴权链路与账号密码登录完全一致。

### 2.4 环境变量

| 变量 | 说明 |
| --- | --- |
| `FORAY_FEISHU_ENABLE` | 总开关，默认 `true` |
| `FORAY_FEISHU_APP_ID` | 飞书应用 App ID（`cli_` 开头），**空值时自动降级 mock** |
| `FORAY_FEISHU_APP_SECRET` | 应用密钥，仅从环境变量读 |
| `FORAY_FEISHU_REDIRECT_URI` | 回调地址，需与飞书后台一致 |
| `FORAY_FEISHU_MOCK_USER_ID` | 缺凭据时用来登录的本地用户 id，默认 `1`（admin） |

模板在 `docker/foray.env.example`，真值写 `docker/foray.env`（已 gitignore）。

---

## 3. 组 / 角色口径

### 3.1 两个维度正交

| 维度 | 载体 | 决定 |
| --- | --- | --- |
| 组 | `system_dept`（部门名）+ `system_post`（岗位编码 `foray-group-*`） | 能看到哪些**数据**（阶段 2 起按组过滤事项/项目） |
| 角色 | `system_role` 的 `foray_*` | 能看到哪些**菜单** |

沿用旧门户 5 个组：机械 / 硬件 / 电控 / 算法 / 运营（迁移靠名字对齐，不得改名）。
角色 5 档：访客 < 队员 < 维护员 < 组长 < 站长。

### 3.2 菜单可见性

| 角色 | 可见菜单 |
| --- | --- |
| 站长（且系统超管） | 全部 8 项 |
| 组长 | 总览 / 考勤 / 项目 / 事项 / 物资采购 / 日程 / 工作台 / 数据质量 |
| 维护员 / 队员 | 总览 / 项目 / 事项 / 物资采购 / 日程 / 工作台 |
| 访客（含未绑组） | 日程 / 工作台 |

菜单清单在 `foray-module-core/.../group/ForayMenuCatalog.java`，与 `web/src/portal/nav.ts`
逐条一致（`tests/test_group_scope.py` 强制比对，前后端不可能各说一套）。

### 3.3 初始化（幂等）

```bash
curl -s -X POST -H "Authorization: Bearer $TOKEN" \
  'http://127.0.0.1:48080/admin-api/foray/group/seed'
# 首次：创建根部门 + 5 个组部门 + 5 个岗位 + 5 个角色
# 再次：createdDepts/createdPosts/createdRoles 均为空
```

角色查重必须基于**一次性快照**（实现里的 `existingRoleCodes`）：yudao 的角色列表走 Cache，
刚建好的角色在同一进程里未必立刻可见，逐次调用 `getRoleList()` 比对会把第二次 seed 的 5 个角色
又判成新建（实测已修，`tests/test_group_scope.py::test_seed_compares_roles_against_one_snapshot` 锁定）。

---

## 4. Element Plus 白标

- 依赖：`element-plus@2.14.9`（`web/package.json`）；
- 主题层：`web/src/shared/styles/element/index.css`，在样式入口里**排第 5、必须在最后**
  —— Element 的 `:root` 变量会覆盖前面的声明，顺序错了白标就不生效；
- 逻辑入口：`web/src/shared/element/theme.ts`（`setupElementPlus` + `forayApi` + `forayFetch`）；
- 示范页：`web/src/portal/pages/MemberPage.vue`（表格 + 标签 + 主按钮 + 组/菜单展示）。

硬约束沿用 plan.md 4.2：

| 约束 | 落实 |
| --- | --- |
| 零圆角 | `--el-border-radius-*` 全 0，组件规则显式 `border-radius: 0` |
| 单一强调色 | 只有 `--el-color-primary` 指向 `--c-yellow`；success/warning/danger/info 用深色变体 |
| 主按钮形态 | 黄底墨字 + 左侧加深竖条 + 右下切角，与自研 `.btn` 一致 |
| 无裸色值 | 主题层全部 `var(--c-*)`，测试扫描 `#hex` 为 0 |
| 移动端 | 900px 断点：输入 16px（防 iOS 聚焦缩放）、点击区 44px |

---

## 5. 构建与启动（与 stage1-data.md 同一套）

```bash
export JAVA_HOME=$PWD/.ref/toolchain/jdk-21.0.13.1+2
export PATH=$JAVA_HOME/bin:$PWD/.ref/toolchain/apache-maven-3.9.9/bin:$PATH
set -a; source docker/foray.env; set +a
mvn -B -o -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package
java -jar foray-server/target/foray-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

前端：

```bash
cd web
npm install
npx vue-tsc --noEmit      # 类型检查
npx vite build            # 产出 dist/
```

---

## 6. 回归测试

| 文件 | 钉住什么 |
| --- | --- |
| `tests/test_feishu_sso.py` | 插件分层齐全、三入口 PermitAll、配置全走环境变量、无硬编码凭据、缺凭据降级 mock、身份不猜、`@AutoConfiguration` 回归 |
| `tests/test_group_scope.py` | 5 组名字与编码、5 档角色严格递增、菜单清单与 nav.ts 逐条一致、游客看不到管理菜单、组角色正交、组解析走 ORM（阶段 2 改造后）、seed 幂等、响应形状 |
| `tests/test_element_theme.py` | 主题层排最后、零圆角、单主色、无裸色值、移动端 16px/44px、单一装配入口、示范页合规并挂载 |
| `tests/test_stage1_auth_doc.py` | 本文件与实现同步（端点、变量、坑） |

```bash
python3 -m pytest tests -q
```

---

## 7. 实测回执（2026-11-29）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 后端打包 | `mvn -B -o -Dmaven.repo.local=$PWD/.ref/m2 -DskipTests package` | BUILD SUCCESS |
| 单体启动 | `java -jar ... --spring.profiles.active=local` | `Started ForayServerApplication`，Tomcat 48080 |
| 缺凭据降级 | `GET /admin-api/foray/feishu/authorize-url` | `mock=true`，`degradeReason=缺少 FORAY_FEISHU_APP_ID, FORAY_FEISHU_APP_SECRET, FORAY_FEISHU_REDIRECT_URI` |
| mock 登录 | `GET /admin-api/foray/feishu/mock-authorize?state=x` | `code=0`，返回 `userId=1` 与 `accessToken` |
| 组初始化（首次） | `POST /admin-api/foray/group/seed` | 建 6 个部门 / 5 个岗位 / 5 个角色，返回 id 列表 |
| 组初始化（再次） | 同上 | `createdDepts=[]`、`createdPosts=[]`、`createdRoles=[]`（幂等） |
| 超管菜单 | `GET /admin-api/foray/me/groups`（admin） | `role=admin`，8 条菜单全给 |
| 组内队员菜单 | 同上（mec001，机械组） | `role=member`，`viewableGroups=[MECHANICAL]`，6 条菜单 |
| 跨组同口径 | 同上（alg001，算法组） | `role=member`，`viewableGroups=[ALGORITHM]`，6 条菜单 |
| 赋组长后菜单 | `POST /admin-api/system/permission/assign-user-role` → 重登 | `role=leader`，8 条菜单（含考勤与数据质量） |
| 前端类型检查 | `cd web && npx vue-tsc --noEmit` | exit 0，无输出 |
| 前端构建 | `cd web && npx vite build` | 成功，`dist/assets/index-*.css` 399.92 kB / `index-*.js` 1040.34 kB |
| 白标生效（产物核对） | 在构建后的 CSS 里检索 | 我们的 `--el-border-radius-base: 0` 与 `--el-color-primary` 位于 Element 官方声明之后（覆盖顺序正确） |
| 回归测试 | `python3 -m pytest tests -q` | 123 passed |

> 角色幂等修复后（2026-11-29 代码审核）：重新打包并重启，连续两次 `POST /admin-api/foray/group/seed`
> 都返回 `createdDepts=[] createdPosts=[] createdRoles=[]`，`/me/groups` 四档角色复测结论不变。

---

## 8. 单体化踩坑（本轮新增，均为实测）

1. **`@AutoConfiguration` 的类不会被组件扫描装配。** `ForayFeishuConfiguration` 标 `@AutoConfiguration`
   时报 `A component required a bean of type 'ForayFeishuProperties' that could not be found`；
   改为 `@Configuration(proxyBeanMethods = false)` + `@EnableConfigurationProperties` 即可。
2. **租户一致性（本轮的临时解法，阶段 2 已废弃）。** 当时 `yudao.tenant.enable=false`，
   yudao 的 INSERT 不再由 `TenantLineInnerInterceptor` 自动补 `tenant_id` 列，于是 seed 出来的部门
   `tenant_id=0`：admin（租户 1）看不到 → 用它建用户时 yudao 判 deptId 不可见而静默写 NULL → 组解析为空。
   当时的临时解法是「`ForayTenantContextFilter` 固定租户 1 + seed 后手工纠正 `tenant_id` + 组解析直读 SQL」。

   > **阶段 2 已改正**：改为打开 `yudao.tenant.enable=true`，把 12 张 `foray_*` 业务表登记进
   > `yudao.tenant.ignore-tables`（它们本就不带 `tenant_id`），`system_*` 表的 `tenant_id` 交回
   > `TenantLineInnerInterceptor` 自动补列。于是手工纠正 `tenant_id` 的代码与直读 SQL 的兜底全部删除，
   > 组解析回到正常 ORM 读取；`ForayTenantContextFilter` 也由 `ForayTokenAuthenticationFilter` 取代。
   > 详见 `docs/stage2-core-business.md` §4.5 与 §8。
3. **`deptService.getDept(id)` 在本工程上下文里对存在的行会返回 null**（租户/缓存双重条件；
   阶段 2 的租户改造后已不再需要绕过）。同一个坑还有 `DeptMapper#selectByParentIdAndName(null, name)`
   生成 `parent_id IS NULL` 查不到根部门（表里是 `0`）。
4. **`postService.getPostList(null)` 返回空列表**（源码 `PostServiceImpl:117`），会把「岗位已存在」
   误判成「不存在」导致重复建岗位；改用 `postMapper.selectList((Collection<Long>) null, (Collection<Integer>) null)`，
   注意必须显式强转，否则报「对 selectList 的引用不明确」。
5. **`PostDO` 继承 `BaseDO`（无 `tenant_id`），`DeptDO` 继承 `TenantBaseDO`（有）**；
   `RoleSaveReqVO` 只有 id/name/code/sort/status/remark，没有 dataScope。
6. **给用户赋角色是 `POST /admin-api/system/permission/assign-user-role`**（不是 PUT），
   body `{"userId":..,"roleIds":[..]}`。

---

## 9. 未联调项（如实标注）

| 项 | 状态 | 原因 / 重跑方式 |
| --- | --- | --- |
| 真实飞书授权换码 | **未联调** | 本机无 `FORAY_FEISHU_APP_ID/SECRET/REDIRECT_URI`。配好三个变量并重启后，`GET /admin-api/foray/feishu/authorize-url` 应返回 `mock=false` 与 `https://open.feishu.cn/open-apis/authen/v1/authorize?...`，浏览器完成授权后回调 `POST /callback` |
| 真实飞书身份 → 本地账号绑定 | **未联调** | 同上；邮箱字段来自 `authen/v1/user_info` 的 `email`，需飞书后台授予该权限，且邮箱域在白名单内 |
| 数据级按组过滤 | **阶段 2 已交付** | 见 `docs/stage2-core-business.md` §4.4；本轮只交付「谁能看到哪些菜单」 |
| `docker compose` 路径 | 未实测 | 见 `docs/stage1-data.md` §8（本机 docker socket 权限） |
| 前端路由 | 骨架用状态切换 | 示范页随外壳渲染；正式路由仍待引入 |

---

## 10. 与 plan.md 的对应

| plan.md 条目 | 本轮落实 |
| --- | --- |
| 阶段 1「底座」出口：能登录 | 飞书 SSO 插件 + mock 降级，登录令牌复用 yudao OAuth2 |
| 阶段 1 出口：能按组看到不同菜单 | 组/角色口径 + `/foray/me/groups`，超管/组长/队员/访客四档实测不同 |
| 4.3-1 方案：白标主题保留旧门户视觉 | Element Plus 主题层 + 一个示范页，零圆角与单一强调色进测试 |
| 4.2 硬约束 | 零圆角、单强调色、无裸色值、移动端 16px/44px 均由测试钉住 |
| 第 7 节拍板 2：继续用飞书登录 | 插件化实现，凭据走环境变量 |