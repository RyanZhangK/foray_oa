# Foray OA 数据库初始化（docker/mysql/init）

此目录由 MySQL 镜像挂到 `/docker-entrypoint-initdb.d`，**只在数据目录尚未初始化时执行**。数据库服务已经启动且有旧卷时，重新 `up` 不是迁移；即使首次导入中途失败，也可能留下已初始化但不完整的卷。不要为修复导入错误而删已有数据卷。保留日志、辨认数据来源；只有明确可丢弃的隔离卷才换新的卷重试。已有数据走[升级与恢复演练](../../../docs/release-verification.md#3-备份恢复迁移与失败回滚演练)。

## 执行顺序

在仓库根执行 `bash docker/fetch-platform-schema.sh`，返回 0 后才能首次起库。MySQL 按文件名顺序执行：

1. `00-yudao-schema.sql`（**本地生成，不入库**）：来自 `yudao-cloud` 固定 commit 的 `sql/mysql/ruoyi-vue-pro.sql`，提供 `system_*` / `infra_*`，不含 `bpm_*`。脚本按固定 SHA256 校验已有或下载文件，拒绝发现 `USE` / `CREATE DATABASE` 的输入。不绕过失败；如需受信离线镜像源，见[下载脚本](../../fetch-platform-schema.sh)中的 URL 与 SHA256 覆盖约定，独立核对内容和摘要。
2. [`01-yudao-bpm-schema.sql`](01-yudao-bpm-schema.sql)：本仓库隔离验证使用的 **8 张最小兼容表**（用户组、分类、表单、流程表达式、流程监听器、OA 请假、流程定义信息、流程抄送记录），不是上游正式 BPM 迁移或 Flowable 全量 schema。`form_fields` / `simple_model` 用 `text`，避免 utf8mb4 下行过大导致 `ERROR 1118` 以及后续初始化被跳过。若已有正式 BPM schema，不能用这份兼容表覆盖；部署前应验证实际版本兼容性。
3. Foray 基础表和种子：`foray_attendance.sql` → `foray_procurement.sql` → `foray_procurement_finance.sql` → `foray_schedule.sql` → `foray_schedule_menu.sql` → `foray_schedule_notify.sql` → `foray_single_tenant_cleanup.sql`。**采购资金必须在采购基础之后**：后者会清理并重建菜单 25700–25799；资金脚本也会重建指定菜单、授权种子。七份文件均与 [`sql/mysql/`](../../../sql/mysql/README.md) 的同名文件逐字对应。

保持默认库名 `foray_oa`：部分基础 SQL 含 `USE foray_oa;`，改 `FORAY_DB_NAME` 不会改 SQL 的实际写入目标。首次起 MySQL/Redis 后，核对 MySQL 初始化日志和平台、BPM、业务表及种子；**容器 healthy 不证明所有脚本或业务已就绪**。

## 初始化结束后再应用增量

合并的 `-- DOWN` 迁移和分离的 `*-down.sql` **都不放进 initdb**。新库基础建表含考勤阈值结构与 3043，并未包含采购对账与公告、假勤申请、组织、消息增量的完整最终态。启动后端前，按[增量清单](../../../sql/mysql/README.md#首次启动前的增量清单)选缺失的 UP；确立生产/既有库的目标、权限变化及回退方案前，不执行任何变更。不要将含 DOWN 的整份 SQL 传给 MySQL。

### 容器内执行已审核的 UP

在仓库根、同一 Bash 会话，先按[锁定隔离 Compose 目标](../../../docs/release-verification.md#锁定隔离-compose-目标)核对项目、环境文件、基础/NAS 文件、镜像、容器及存储。将 `target_compose` 设为经核对的目标数组（新库可用 `target_compose=("${source_compose[@]}")`；升级预演用独立恢复数组 `target_compose=("${restore_compose[@]}")`，不误用备份源）。再确认目标库和 `approved_up_file`（设为已审核的 UP 文件）及无意外 `USE`。已有库需先停写、验证备份。

```bash
test -n "${approved_up_file:-}" && test -s "$approved_up_file" &&
  "${target_compose[@]}" exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot foray_oa' < "$approved_up_file"
```

上例读取 MySQL 容器内部已有的初始化环境变量，不从宿主展开或打印口令；变量不等于数据库已完成轮换后的实际口令，不能用改 env 文件来替代轮换。应用运行账号不使用 root；不回显环境、不开 shell 跟踪。迁移后核对权限、表结构和数据，再启动应用并验证健康与业务。
