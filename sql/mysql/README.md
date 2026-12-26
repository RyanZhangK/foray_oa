# Foray OA 数据库脚本约定（sql/mysql）

本目录只放**约定与模板**，具体业务表由各模块负责人按约定补充（本文档不写具体表）。

## 1. 基本信息

| 项 | 约定 |
| --- | --- |
| 库名 | `foray_oa` |
| 字符集 / 排序规则 | `utf8mb4` / `utf8mb4_unicode_ci`（与上游 `ruoyi-vue-pro.sql` 一致；字符级也显式写 `CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci`） |
| 存储引擎 | `InnoDB` |
| 主键 | `id bigint NOT NULL AUTO_INCREMENT` |
| 平台表 | 复用上游 `ruoyi-vue-pro.sql`（system / infra / bpm 模块表），本目录**不重复建** |
| 文件命名 | `foray_<domain>_*.sql`，domain ∈ `schedule` / `attendance` / `procurement`，例：`foray_schedule_event.sql` |
| 可重复执行 | 建表一律 `CREATE TABLE IF NOT EXISTS`；脚本可反复执行不报错 |
| 脚本头 | `SET NAMES utf8mb4;` + `USE foray_oa;`（与上游脚本风格一致） |

### 1.1 已登记脚本

| 脚本 | 内容 | 备注 |
| --- | --- | --- |
| `foray_attendance.sql` | 考勤模块建表（打卡 / 规则 / 周结算快照 / 逐日明细 / 请假 / 值日 / 结算日志）+ 全局默认规则种子 + 菜单权限 | 全量建表，可重复执行 |
| `foray_attendance_rule_grades.sql` | 考勤阈值分级迁移：规则表加 `grade`/`applies_to`/`priority`、新表 `foray_attendance_rule_target`、快照表加 `base_required_minutes_per_week`、口径文案 `>` → `>=`、补 `rookie`/`manager`/`long_leave` 示例档位 | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段 |
| `foray_attendance_week_team_menu.sql` | 旧库补考勤全队查看权限菜单 3043（`foray:attendance:week:team:query`），不授予任何角色 | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段；新库已由 `foray_attendance.sql` 获得最终态；有效同码跳过、占用/异码/已删行显式 `SIGNAL 45000` 中止 |
| `foray_procurement_reconcile.sql` | 采购审批对账（OA-06 / OA-07）：新表 `foray_procurement_reconcile_audit`（唯一键保证同一修复不重复审计）、新增权限码 `foray:procurement:reconcile`（菜单 25710，不绑真实角色）、维护员角色默认收回 submit/cancel/purchase/close | 见 §6「增量迁移」；文件末尾带 `-- DOWN` 回滚段，只执行 UP 段 |
| `foray_procurement_finance.sql` | 采购资金（OA-25–OA-29）：资金表 / 流水 / 对账 / 凭证 / 幂等 / 应退返还 / 采购人指定 + 菜单 25730–25753、角色 25701–25704、归还通知模板种子 | 必须晚于 `foray_procurement.sql` 执行（后者会清理 25700–25799 并重建）；无 DOWN 段（基础建表 + 种子）；可重复执行 |
| `foray_procurement.sql` / `foray_schedule*.sql` / `foray_single_tenant_cleanup.sql` | 采购 / 日程 / 单租户清理 | 由各模块负责人维护（`foray_procurement.sql` 已同步 25710 菜单声明且不授予维护员角色） |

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

## 6. 增量迁移（给已有表加列 / 加表）

线上库已有数据时，**不要**改历史脚本里的 `CREATE TABLE IF NOT EXISTS` 去「顺手加列」——
它对新库有效，对老库是空操作。正确做法：

1. 新建 `foray_<domain>_<变更>.sql`（例：`foray_attendance_rule_grades.sql`），在上面 §1.1 登记；
2. 文件结构 `UP（迁移）` + 文件末尾 `-- DOWN` 回滚段，回滚段自己也要可重复执行；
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
5. 迁移脚本请用 `mysql < 文件`（或 `docker exec -i ... mysql < 文件`）执行，
   存储态 `PREPARE` 是会话级对象，多语句分片提交的客户端会报 `stmt` 不存在。
6. `foray_attendance_week_team_menu.sql` 用 `DELIMITER` 存储过程保证「检查 → 插入/拒绝」原子语义：
   - 3043 已是目标权限的有效行：跳过并保留原行/授权（幂等）；
   - 3043 被其它权限占用、已软删除，或同一 `foray:attendance:week:team:query` 已在其它有效菜单下：
     显式 `SIGNAL SQLSTATE '45000'` 中止，不覆盖、不重复插入，需人工核对；
   - 不写 `system_role_menu`（不扩大权限）；DOWN 只删除 `creator='foray_attendance_week_team_menu_migration'`
     的 3043 及其关联，预存菜单（`creator='system'`）与全部授权保留。
7. 合并式 UP/DOWN 迁移的加载链（不要重复 stage）：`docker/mysql/init` 只保留最终态，不复制这两个带 DOWN 的文件；
   `docker/verify/qa/api/run.sh` 的 `migrate-main` 只执行 UP；`docker/verify/qa/api/test_migration.py` 在临时库
   rewind 后验证 UP×2 → DOWN×2 → UP 与冲突/预存无损；`docker/verify/release-drill.sh` 的 `MIGRATION_SPECS`
   登记 `combined:` 项，在第 3 步真实执行 UP→DOWN→UP；`docker/verify/qa/api/oa_migrations.py` 只 stage OA pair
   （10/11a/15/18），不处理这两个合并文件，避免重复 stage/DOWN。