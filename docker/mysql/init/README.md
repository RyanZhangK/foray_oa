# Foray OA 数据库初始化（docker/mysql/init）

本目录的脚本会被 MySQL 镜像的 `/docker-entrypoint-initdb.d` 钩子执行，**仅在数据卷为空（首次启动）时执行一次**。
数据卷非空时不会重新执行；需要重建时先确认已备份，再 `docker compose down -v`（会删除数据卷）。

## 执行顺序

镜像按**文件名字母序**执行：

1. `00-yudao-schema.sql`（**本地生成，不入库**）—— 上游 yudao 平台表（`system_*` / `infra_*` 等）。
   由 `bash docker/fetch-platform-schema.sh` 下载固定 commit 的 `ruoyi-vue-pro.sql` 并校验 SHA256；
   缺失时 `foray_*` 的菜单/模板种子会因找不到 `system_menu` 等表而失败。
2. `01-yudao-bpm-schema.sql` —— Foray 采购审批所需的最小 BPM 兼容表（流程定义/实例、任务、表单、
   监听器、用户组、分类、OA 请假）。**不是完整 BPM 模块**；需要完整 BPM 能力时改用上游官方建表脚本。
   `bpm_process_definition_info.form_fields` / `simple_model` 使用 `text` 而非 `varchar(5000/10000)`：utf8mb4 下整行字节超过 MySQL 65535 限制会导致初始化在 `ERROR 1118` 中止，后续 `foray_*.sql` 不会执行。
3. `foray_attendance.sql` → `foray_procurement.sql` → `foray_procurement_finance.sql` → `foray_schedule.sql`
   → `foray_schedule_menu.sql` → `foray_schedule_notify.sql` → `foray_single_tenant_cleanup.sql`
   —— 本仓库三个业务域的建表与种子（`foray_procurement_finance.sql` 必须在 `foray_procurement.sql` 之后，后者会清理并重建 25700–25799 菜单）。

顺序是安全的：BPM 与菜单/角色种子引用的平台表由第 1 步先建好；`foray_*` 基础建表脚本
`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`，可重复执行，不会覆盖已有业务数据。

## 平台表为什么不在仓库里

上游 yudao 的平台表体量很大且由上游维护。上游 `ruoyi-vue-pro.sql` 只含 `system_*` / `infra_*`，
**不含 `bpm_*`**，因此本仓库补了 `01-yudao-bpm-schema.sql`。平台 SQL 是构建/部署时下载的产物，
不提交到版本库；固定 commit 与校验值写在 `docker/fetch-platform-schema.sh` 里，替换上游版本时
必须同步更新校验值并在 PR 中说明。

## 增量迁移不在这里

`sql/mysql/foray_attendance_rule_grades.sql`、`sql/mysql/foray_attendance_week_team_menu.sql` 是**增量迁移**，文件末尾带 `-- DOWN` 回滚段。
若把整个文件直接丢进初始化目录，DOWN 段会把 UP 段刚加的结构/菜单又撤掉。**不要**把它们复制进本目录。
新库的基础建表 `foray_attendance.sql` 已包含对应的三列、新表与 3043 菜单（最终态）；旧库只需执行各迁移的 UP 段：

```bash
# 旧库补 3043（foray:attendance:week:team:query），不授予任何角色
sed '/^-- DOWN/,$d' sql/mysql/foray_attendance_week_team_menu.sql | \
  docker compose exec -T mysql mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" foray_oa
# 旧库补考勤阈值分级结构与示例档位
sed '/^-- DOWN/,$d' sql/mysql/foray_attendance_rule_grades.sql | \
  docker compose exec -T mysql mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" foray_oa
```

`--default-character-set=utf8mb4` 不能省，否则中文注释会被写成乱码。完整 UP → DOWN → 再 UP 与失败回滚流程
见 [`docs/release-verification.md`](../../../docs/release-verification.md)。

`foray_attendance_week_team_menu.sql` 的边界：已存在同权限有效 3043 时跳过并保留原行与授权；3043 被其它权限/已删除
占用、或同权限码已挂在其它有效菜单下时，UP 会 `SIGNAL 45000` 显式中止（不覆盖、不重复插入）。DOWN 只删除带归属标记
`creator='foray_attendance_week_team_menu_migration'` 的 3043 及其角色关联，init 预存的 `creator='system'` 菜单
与全部授权无损；重复 UP/DOWN 都是幂等的。本迁移只定义权限，不向任何角色授权。

## 与 sql/mysql/ 的关系

本目录中的 7 个 `foray_*.sql` 是 `sql/mysql/` 同名脚本的**逐字副本**，供 `docker compose` 一键起库使用；
交付前用 `cmp` 比对一致。`01-yudao-bpm-schema.sql` 与 `00-yudao-schema.sql` 是 Docker 初始化的补充，
不放 `sql/mysql/`。脚本的约定（必备字段、索引命名、可重复执行、增量迁移写法）见
[`sql/mysql/README.md`](../../../sql/mysql/README.md)；修改表结构时两个目录要同步，避免
「本地手工导入」和「compose 首次启动」得到不同的库。
