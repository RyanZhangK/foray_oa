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