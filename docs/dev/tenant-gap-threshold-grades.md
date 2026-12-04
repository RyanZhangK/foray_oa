# 多租户开关与阈值档位：一个会埋雷的前提

> 结论先行：**当前 `yudao.tenant.enable` 实际为 `false`，多租户拦截器整体不加载。**
> 阈值档位功能在设计上依赖「框架自动拼 `tenant_id = 当前租户`」，这个前提在当前部署下不成立。
> 现在功能表面能跑，但只要有人打开多租户开关，所有新建档位会瞬间失联。

## 1. 实测事实

在 NAS（`192.168.15.163:18080`）上逐条验证得到：

| 操作 | 期望 | 实测 |
|---|---|---|
| `POST /foray/attendance/rule`（带 `tenant-id: 1`） | 落库 `tenant_id=1` | 落库 **`tenant_id=0`** |
| `POST`（带 `tenant-id: 0`） | 落库 `tenant_id=0` | 落库 `tenant_id=0` |
| `POST`（不带租户头） | 600 异常或落库 1 | 落库 **`tenant_id=0`** |
| `GET /foray/attendance/rule/list` | 只返回本租户 + 全局档 | 返回 **全部** 档位（含 `tenant_id=0` 和 `1`） |
| `foray_attendance_rule_target` 插入 | 与规则同租户 | 落库 `tenant_id=1`（建表默认值） |

三组对照实验（头分别为 `1` / `0` / 不存在）**全部落 `tenant_id=0`**，证明请求头对结果毫无影响。

## 2. 根因

`foray-server/src/main/resources/application-nas.yaml:53-54`：

```yaml
yudao:
  tenant:
    enable: false # Foray 为单组织，tenant_id 固定 1
```

`application.yaml:168-169` 同样是 `enable: false`。jar 内已确认这两个值都是字面量 `false`。

而 `YudaoTenantAutoConfiguration` 的加载条件是：

```java
@ConditionalOnProperty(prefix = "yudao.tenant", value = "enable", matchIfMissing = true)
```

`enable: false` → 整个自动配置类不加载 → 以下组件全部不存在：

- `TenantLineInnerInterceptor`（INSERT 时补 `tenant_id`、SELECT 时拼过滤条件）
- `TenantContextWebFilter`（把请求头 `tenant-id` 写进 `TenantContextHolder`）
- `TenantSecurityWebFilter`、`TenantIgnoreAspect` 等

**所以：**

- INSERT 不补租户号 → 走 MySQL 列默认值。规则表默认 `0`，挂靠表默认 `1`，两张表的默认值还不一致。
- SELECT 不过滤 → 所有租户的行都能被读到。

## 3. 为什么之前没人发现

因为**现在恰好能工作**：

- 用户全在 `tenant_id=1`（19 人，`MIN(id)=1`）。
- 规则种子 2/3/4 是 `tenant_id=1`。
- 因为查询不过滤，`tenant_id=1` 的档位照样能被读到。

于是「档位命中」在实测里是通的（已把 user 100 挂到 manager 档验证过：
`grade=manager, matchedBy=USER:100, requiredMinutes=1500`）。

## 4. 什么时候会炸

打开多租户（`env/foray.env:26` 的注释明确表达了想打开的意图：

> 多租户：与本地一致打开。关掉会让 BPM 待办按 tenant 过滤不到（租户 0 与 1 混写）。

）的那一瞬间：

1. 查询开始拼 `tenant_id = 1` 过滤；
2. 所有历史上 `tenant_id=0` 新建的档位（`verify_tmp`、`tenant_probe`、以及今后每一个新建档位）**全部失联**；
3. 挂靠表因为默认 1 反而还在 —— 于是出现「档位不见了但挂靠还在」的孤儿数据；
4. 全局兜底档（`tenant_id=0` 的 `default`）因为走 `TenantUtils.executeIgnore` 手写 SQL，反而还能读到 —— 于是所有人的阈值会**静默回落到 1800**，业务上表现为「配了档位但不生效」。

这是典型的「配置一处、塌一片」，而且没有任何报错。

## 5. 建议的处理方式（未执行，需决策）

这是个**架构级决定**，牵动 BPM 待办等其它模块，本鲸鱼娘不擅自改。

### 方案 A：明确维持单组织，把假设写死

- `enable: false` 保持不变；
- **同时**把两张表的 `tenant_id` 默认值统一，并在 `ForayAttendanceRuleServiceImpl.createRule` 里**显式** `setTenantId(1L)`（不依赖框架自动填充）；
- 删掉 `ForayAttendanceRuleMapper` 里「框架自动拼 `tenant_id`」的注释，改成「单组织模式下不拼，代码显式赋值」；
- 好处：改动最小，行为可预测；
- 代价：`TenantUtils.executeIgnore` 那些调用变成无意义代码，可清理但不必。

### 方案 B：打开多租户

- `enable: true`，`TenantContextWebFilter` 生效，INSERT 自动补 1；
- 需要先做数据迁移：把现存 `tenant_id=0` 的业务档位（非全局兜底）全部改成 1；
- 需要回归 BPM、system 等模块；
- 风险与工作量都明显更大。

**本鲸鱼娘的倾向**：当前阶段选 A。理由 —— 单组织部署是既定事实（`system_users` 全在租户 1），多租户是为 yudao 基座预留的能力，Foray 没有第二个租户的迹象。把假设显式写进代码，比留一个「配置开关一拨就炸」的隐式依赖安全得多。

若采纳 A，需要改的地方：

- `sql/mysql/foray_attendance.sql` 与 `foray_attendance_rule_grades.sql`：`tenant_id` 默认值统一（规则表 0、挂靠表 1 的差异必须消除）
- `ForayAttendanceRuleServiceImpl.createRule`：显式 `setTenantId`，或统一走一个常量
- `ForayAttendanceRuleMapper`：修正与实现不符的注释
- 加一条回归测试：`createRule` 后断言 `tenantId` 非 0 且等于预期值

## 6. 不影响的部分

- 全局兜底档逻辑（`selectDefaultGlobalRule` 手写 `tenant_id = 0`）在 `enable: false` 下**照常工作**，因为它不依赖拦截器。
- 「部门链匹配」「priority 优先」「请假折算」这些与租户无关，全绿。
- 本次审查发现的 3 个 P0 与租户无关，正在修。