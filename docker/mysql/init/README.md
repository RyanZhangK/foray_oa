# Foray OA 数据库初始化（docker/mysql/init）

本目录的脚本会被 MySQL 镜像的 `/docker-entrypoint-initdb.d` 钩子执行，**仅在数据卷为空（首次启动）时执行一次**。

## 执行顺序

镜像按**文件名字母序**执行：`foray_attendance.sql` → `foray_procurement.sql` → `foray_schedule.sql`
→ `foray_schedule_menu.sql` → `foray_schedule_notify.sql` → `foray_single_tenant_cleanup.sql`。

顺序是安全的：菜单/角色种子（`_menu`、`_notify`）引用的 `system_menu`、`system_role`、
`system_notify_template` 属于上游平台表，建表脚本本身不含这部分（见下方「平台表」一节）。

## 平台表要先建

本目录**只包含 Foray 三个自建域**（日程 / 考勤 / 采购）的表。上游 yudao 的平台表
（`system_*` / `infra_*` / `bpm_*`，含 `system_menu`、`system_role`、`system_notify_template`、
`system_users` 等）不在此列——它们体量很大且由上游维护，请从
[yudao](https://github.com/YunaiV/yudao-cloud) 对应的初始化脚本导入到同一个 `foray_oa` 库，
再启动后端。

> 菜单种子（`foray_*_menu.sql`）用 `INSERT IGNORE` / `NOT EXISTS` 去重，平台表已存在时可重复执行。

## 增量迁移不在这里

`sql/mysql/foray_attendance_rule_grades.sql` 是**增量迁移**，文件末尾带 `-- DOWN` 回滚段。
若直接丢进初始化目录，DOWN 段会把 UP 段刚加的结构又撤掉。手工执行时也必须先切出 UP 段：

```bash
# 只取 UP 段（到 "-- DOWN" 之前）再执行
sed '/^-- DOWN/,$d' sql/mysql/foray_attendance_rule_grades.sql | \
  docker compose exec -T mysql mysql --default-character-set=utf8mb4 -uforay -p"$FORAY_DB_PASSWORD" foray_oa
```

`--default-character-set=utf8mb4` 不能省，否则中文注释会被写成乱码。

## 与 sql/mysql/ 的关系

本目录文件是 `sql/mysql/` 中基础建表脚本的**逐字副本**，供 `docker compose` 一键起库使用。
脚本的约定（必备字段、索引命名、可重复执行、增量迁移写法）见 [`sql/mysql/README.md`](../../../sql/mysql/README.md)；
修改表结构时两个目录要同步，避免「本地手工导入」和「compose 首次启动」得到不同的库。