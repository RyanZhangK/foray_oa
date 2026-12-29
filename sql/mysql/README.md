# Foray OA 数据库脚本约定（sql/mysql）

本目录维护 Foray 业务表、种子与增量迁移；平台表与最小 BPM 兼容表的来源见[初始化说明](../../docker/mysql/init/README.md)。文中命令从仓库根运行，只用于自有本地或已授权的隔离环境。已有数据的库走[增量迁移](#6-增量迁移)，不能重跑新库导入。

## 1. 基本信息

| 项 | 约定 |
| --- | --- |
| 库名 | `foray_oa` |
| 字符集 / 排序规则 | 业务表默认 `utf8mb4` / `utf8mb4_unicode_ci`；平台 SQL 可显式使用 `utf8mb4_bin`，NAS 覆盖层的服务器默认也是 `utf8mb4_bin`。不为统一排序规则而改既有表 |
| 存储引擎 | `InnoDB` |
| 主键 | `id bigint NOT NULL AUTO_INCREMENT` |
| 平台表 | `system_*` / `infra_*` 来自固定上游 SQL；`bpm_*` 兼容表另行初始化，本目录不重复建 |
| 文件命名 | `foray_<domain>_*.sql`，domain ∈ `schedule` / `attendance` / `procurement`，例：`foray_schedule_event.sql` |
| 可收敛到新库最终态 | 基础建表用 `CREATE TABLE IF NOT EXISTS`；菜单、角色和权限种子可能删除再建，不可在旧库盲目重放 |
| 脚本头 | `SET NAMES utf8mb4;`；现有部分文件含 `USE foray_oa;`，客户端传入库名并不能覆盖该语句 |

### 1.1 已登记脚本

| 脚本 | 内容 | 备注 |
| --- | --- | --- |
| `foray_attendance.sql` | 考勤模块建表（打卡 / 规则 / 周结算快照 / 逐日明细 / 请假 / 值日 / 结算日志）+ 全局默认规则种子 + 菜单权限 | 新库基线，不在已有库上整导 |
| `foray_attendance_rule_grades.sql` | 考勤阈值分级迁移：规则表加 `grade`/`applies_to`/`priority`、新表 `foray_attendance_rule_target`、快照表加 `base_required_minutes_per_week`、口径文案 `>` → `>=`、补 `rookie`/`manager`/`long_leave` 示例档位 | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段 |
| `foray_attendance_week_team_menu.sql` | 旧库补考勤全队查看权限菜单 3043（`foray:attendance:week:team:query`），不授予任何角色 | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段；新库已由 `foray_attendance.sql` 获得最终态；有效同码跳过、占用/异码/已删行显式 `SIGNAL 45000` 中止 |
| `foray_procurement_reconcile.sql` | 采购审批对账（OA-06 / OA-07）：新表 `foray_procurement_reconcile_audit`（唯一键保证同一修复不重复审计）、新增权限码 `foray:procurement:reconcile`（菜单 25710，不绑真实角色）、维护员角色默认收回 submit/cancel/purchase/close | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段，只执行 UP 段 |
| `foray_procurement_finance.sql` | 采购资金（OA-25–OA-29）：资金表 / 流水 / 对账 / 凭证 / 幂等 / 应退返还 / 采购人指定 + 菜单 25730–25753、角色 25701–25704、归还通知模板种子 | 必须晚于 `foray_procurement.sql` 执行（后者会清理 25700–25799 并重建）；无 DOWN 段；重置部分权限种子，不是无副作用的增量 |
| `foray_procurement.sql` / `foray_schedule*.sql` / `foray_single_tenant_cleanup.sql` | 采购 / 日程 / 单租户清理 | 由各模块负责人维护（`foray_procurement.sql` 已同步 25710 菜单声明且不授予维护员角色） |

## 新库手工初始化

仅在独立 MySQL 8.0 实例且 **`foray_oa` 不存在**时执行；若建库报已存在，停止并走已有库流程。库名不要改：例如 `foray_attendance.sql` 会显式 `USE foray_oa;`。命令从仓库根运行；`-p` 由客户端交互提示（不把口令放在命令行）。用受控初始化账号执行 DDL、存储过程和种子 DML；示例用本机 `root`，应用运行账号与初始化账号分开。

```bash
(
  set -euo pipefail
  bash docker/fetch-platform-schema.sh
  mysql_cmd=(mysql --protocol=TCP -h 127.0.0.1 -P 3306 -uroot -p --default-character-set=utf8mb4)
  "${mysql_cmd[@]}" -e 'CREATE DATABASE foray_oa CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;'
  for f in docker/mysql/init/00-yudao-schema.sql docker/mysql/init/01-yudao-bpm-schema.sql; do
    "${mysql_cmd[@]}" foray_oa < "$f"
  done
  for f in foray_attendance.sql foray_procurement.sql foray_procurement_finance.sql \
           foray_schedule.sql foray_schedule_menu.sql foray_schedule_notify.sql \
           foray_single_tenant_cleanup.sql; do
    "${mysql_cmd[@]}" foray_oa < "sql/mysql/$f"
  done
)
```

新库基础脚本已带考勤阈值结构及 3043 权限定义，但不等于当前应用所需的完整 schema：还要按[首次启动前的增量清单](#首次启动前的增量清单)应用对应 UP。`bpm_*` 兼容表存在也不等于流程已经部署：首次应用启动后还须核对数据库中的 BPM 定义与业务冒烟，不能只看 `/actuator/health`。

## 2. 每张表必备字段（缺一不可）

```sql
`tenant_id`   bigint      NOT NULL DEFAULT 1 COMMENT '租户编号，单组织固定 1',
`creator`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '创建者',
`create_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
`updater`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '更新者',
`update_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
`deleted`     bit(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除'
```

说明：

- `tenant_id` 固定 1：平台配置 `yudao.tenant.enable: false`，表里仍保留该列，便于日后若开多租户无需改表。
- 审计字段由 yudao 的 `BaseDO` / MyBatis-Plus 自动填充维护，业务代码不要手工赋值。
- `deleted` 为逻辑删除位，配合 `mybatis-plus.global-config.db-config.logic-delete-value=1 / logic-not-delete-value=0`。

## 3. 索引命名

| 类型 | 前缀 | 示例 |
| --- | --- | --- |
| 普通索引 | `idx_` | `INDEX idx_event_start_time (start_time) USING BTREE` |
| 唯一索引 | `uk_` | `UNIQUE INDEX uk_event_code (code) USING BTREE` |

- 索引名全局唯一（MySQL 索引名是表级命名空间，但排障时全局唯一更省事）。
- 业务主键 / 外部唯一编码用 `uk_`；按时间、状态、外键的查询用 `idx_`。

## 4. 建表模板

```sql
SET NAMES utf8mb4;

-- ----------------------------
-- 模板：请替换 foray_xxx 与字段
-- ----------------------------
CREATE TABLE IF NOT EXISTS `foray_xxx`
(
    `id`          bigint                                                     NOT NULL AUTO_INCREMENT COMMENT '编号',
    -- ==== 业务字段：按业务补充 ====
    `name`        varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '名称',
    -- ==== 必备字段：顺序与命名不得改动 ====
    `tenant_id`   bigint                                                     NOT NULL DEFAULT 1 COMMENT '租户编号，单组织固定 1',
    `creator`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '创建者',
    `create_time` datetime                                                   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '更新者',
    `update_time` datetime                                                   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)                                                     NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_xxx_create_time` (`create_time`) USING BTREE
) ENGINE = InnoDB
  AUTO_INCREMENT = 1
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '模板表：请勿直接执行';
```

> 上例仅为**模板**，`foray_xxx` 不是真实表；真实表由 `sql/mysql/foray_<domain>_*.sql` 各自补充。

## 5. 业务表补充时的检查清单

1. 表名 / 文件名以 `foray_` 开头，文件放 `sql/mysql/`；
2. 必备 6 个字段齐全，`id` 自增主键；
3. `utf8mb4_unicode_ci`、`InnoDB`、`CREATE TABLE IF NOT EXISTS` 三项齐全；
4. 索引按 `idx_` / `uk_` 命名，覆盖真实查询条件；
5. 表注释 `COMMENT` 非空，字段注释中文说明；
6. 不建外键（与上游一致，靠应用层保证）；
7. 需要初始化数据时，用 `INSERT ... ON DUPLICATE KEY UPDATE` 或先删后插，保证脚本可重复执行。

## 6. 增量迁移

线上库已有数据时，**不要**改历史脚本里的 `CREATE TABLE IF NOT EXISTS` 去「顺手加列」——
它对新库有效，对老库是空操作。正确做法：

1. 新建 `foray_<domain>_<变更>.sql`（例：`foray_attendance_rule_grades.sql`），在上面 §1.1 登记；
2. 使用清晰的 UP/DOWN 边界：现有合并文件以 `-- DOWN` 分段，也有对应的 `*-up.sql` / `*-down.sql`；上下行都要在隔离库验证，回退有损时必须写明；
3. MySQL 8.0 **不支持** `ADD COLUMN IF NOT EXISTS`，统一用下面这种写法（已验证 MySQL 8.0.46）：

```sql
SET @col_exists := (SELECT COUNT(1)
                    FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME = 'foray_xxx'
                      AND COLUMN_NAME = 'new_col');
SET @ddl := IF(@col_exists = 0,
               'ALTER TABLE `foray_xxx` ADD COLUMN `new_col` int NOT NULL DEFAULT 0 COMMENT ''中文注释''',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
```

4. 用 `PREPARE` 或 `mysql -e` 执行时，**语句里含中文注释/中文文案，必须先 `SET NAMES utf8mb4`**，
   否则注释会被二次编码写成乱码（`æ˜¯å¦…`）。历史上 `foray_attendance_*` 的 `deleted` 列注释就是这么坏的；
5. 使用 MySQL 客户端在同一连接执行审核后的 UP 或 DOWN 段（不使用 `--force`）。`PREPARE` 是会话级对象，`DELIMITER` 是客户端指令；不能拆成独立请求，也不能把合并文件整份传给客户端。
6. `foray_attendance_week_team_menu.sql` 用 `DELIMITER` 定义存储过程执行「检查 → 插入/拒绝」：
   - 3043 已是目标权限的有效行：跳过并保留原行/授权（幂等）；
   - 3043 被其它权限占用、已软删除，或同一 `foray:attendance:week:team:query` 已在其它有效菜单下：
     显式 `SIGNAL SQLSTATE '45000'` 中止，不覆盖、不重复插入，需人工核对；
   - 不写 `system_role_menu`（不扩大权限）；DOWN 只删除 `creator='foray_attendance_week_team_menu_migration'`
     的 3043 及其关联，预存菜单（`creator='system'`）与全部授权保留。
7. 采购对账 25710 在部分基础库可能已存在；UP 不另授角色，但会收回角色 25700 的四个写权限。DOWN 会删审计表并移除匹配的 25710，对仍存在的对应菜单按旧种子重建角色权限关系，**不会还原任意现场授权**。先核对菜单 ID、权限码及角色现状并备份，不以 DOWN 替代备份。

### 首次启动前的增量清单

下表按[发布演练的显式清单](../../docker/verify/release-drill.sh)排列，不扫描目录批量导入。新库在基础导入后、应用启动前应用缺失的 UP；考勤前两项的基础结构/3043 已就位，需补样例档位或在演练中核对幂等时，分别验证并选择相应 UP。已有库则先核对源版本、菜单和表结构，只应用已审批的缺失项（原序 UP，回退时依赖逆序）。

| 顺序 | 脚本 | 导入规则 |
| --- | --- | --- |
| 1 | [考勤阈值](foray_attendance_rule_grades.sql) | 合并文件，仅 UP；含示例档位 |
| 2 | [考勤全队菜单](foray_attendance_week_team_menu.sql) | 合并文件，仅 UP；不授予角色 |
| 3 | [采购对账](foray_procurement_reconcile.sql) | 合并文件，仅 UP；补审计表并收口权限 |
| 4 | 公告 [UP](oa-10-up.sql) / [DOWN](oa-10-down.sql) | 只执行所需方向 |
| 5 | 假勤申请 [UP](../../yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-up.sql) / [DOWN](../../yudao-module-foray-attendance/yudao-module-foray-attendance-server/src/main/resources/sql/oa11a-down.sql) | 脚本位于考勤模块，不能只扫描本目录 |
| 6 | 组织 [UP](oa-15-up.sql) / [DOWN](oa-15-down.sql) | 只执行所需方向 |
| 7 | 消息 [UP](oa-18-up.sql) / [DOWN](oa-18-down.sql) | 只执行所需方向 |

采购资金不是这张 UP/DOWN 清单的一项。已有库缺资金表时，要在备份副本确认采购基础表和父菜单 25701 已存在，再核对 25708、25730–25753、角色 25701–25704、维护员 25700 的现有授权及通知种子。仅在完成影响评估、获批并验证备份后执行资金脚本；**不要为了补资金表而再次运行采购基础脚本**。资金脚本会移除旧 25708 及相关授权、重建资金菜单及固定角色授权种子。无配套 DOWN，不能承诺任意已有库直接回退；使用已验证的备份和旧应用恢复计划。

### 安全切分与执行

以下只在 **隔离 `foray_oa`** 上示范拆出一个合并迁移，不执行 DOWN。先检查 UP 文件内容、目标库和变更范围，再用单连接执行；只需要独立 UP 文件时，审核后直接导入表中相应的 `*-up.sql`。`awk` 仅将**首个** `-- DOWN` 当作边界；阈值脚本的 DOWN 段内还含同前缀的小节，不能按所有标记切分。没有首标记、任一段为空或切分失败则停止。

```bash
(
  set -euo pipefail
  umask 077
  dir=$(mktemp -d)
  f=sql/mysql/foray_procurement_reconcile.sql
  test -s "$f"
  awk '/^-- DOWN/{found=1; exit} {print} END{if (!found) exit 1}' "$f" > "$dir/up.sql"
  awk 'found{print; next} /^-- DOWN/{found=1} END{if (!found) exit 1}' "$f" > "$dir/down.sql"
  test -s "$dir/up.sql" && test -s "$dir/down.sql" || exit 1
  printf '审阅 %s/up.sql 和 %s/down.sql；只向指定隔离库导入已批准的一段。\n' "$dir" "$dir"
)
```

本机客户端可用 `mysql --protocol=TCP -h 127.0.0.1 -P 3306 -uroot -p --default-character-set=utf8mb4 foray_oa < "$approved_up_file"`（将变量指向已审核的 UP）。Compose 使用[容器内客户端](../../docker/mysql/init/README.md#容器内执行已审核的-up)。检查段内的 `USE`，不可把目标库参数当成隔离措施；不同名称的隔离库分别由演练脚本显式剥离 `USE` 后选库。迁移后重核表/索引、权限与业务数据；失败时先停写、保留证据，按[备份恢复与回退步骤](../../docs/release-verification.md#3-备份恢复迁移与失败回滚演练)决策，不自动执行 DOWN。
