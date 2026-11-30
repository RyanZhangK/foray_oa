-- =====================================================================================
-- Foray 战队 OA · 阶段 4 汇总与迁移（迁移期专用表）
--
-- 依据：docs/stage0-id-mapping.md 第 2 节（foray_legacy_id_map）、第 5 节（校验口径与
--       foray_migration_issue）、第 6 节（批次回滚），docs/stage0-field-mapping.md 第 4 节
--       （「迁移」一行的三张表），以及 plan.md 第 5 节阶段 4 与第 6.1 节（真源与迁移）。
-- 目标库：MySQL 8.0，InnoDB，utf8mb4 / utf8mb4_bin（与其他 foray_* 脚本一致）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，
--       本脚本可重复执行且不会报 "Duplicate key name"（由 tests/test_migration_schema.py 锁定）。
--
-- 与既有脚本的关系：本文件只负责迁移域，独立于 foray-schema.sql /
--       foray-procurement-schema.sql / foray-attendance-schema.sql，四个文件都能在空库上直接跑，
--       顺序先后不影响结果。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与所有 foray_* 业务表一致，**不带 tenant_id**——战队只有一个租户，
--       这三张表都在 application.yaml 的 yudao.tenant.ignore-tables 里。
--
-- 为什么这三张表是迁移期专用：迁移稳定一个月后 foray_legacy_id_map 会归档到只读 schema
--       （plan.md 阶段 5 的收口项），foray_migration_issue 与 foray_migration_batch 只服务于
--       「迁移差异清单为空或已逐条签认」这条出口条件，运行期不参与业务查询。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 旧 id 映射 foray_legacy_id_map
--
--    uk_table_legacy (legacy_table, legacy_id) 是整条迁移的幂等基石：
--    同一份飞书导出重复跑，命中唯一键的记录走 update 分支而不是再插一条业务行。
--
--    checksum 存的是「旧记录规范化后的 JSON」的 sha256。再次导入时若 checksum 与库里的
--    不一致，说明源数据在迁移期间被人改过 —— 这种漂移进 foray_migration_issue
--    （kind = checksum_drift），不静默覆盖旧值。
--
--    batch_no 让「整批回滚」成为一条可审计的 SQL：
--    DELETE FROM foray_legacy_id_map WHERE batch_no = ? AND legacy_table = ?，
--    对应的业务行按 target_id 同事务删除（docs/stage0-id-mapping.md 第 6 节 L1）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_legacy_id_map (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    legacy_table VARCHAR(32)  NOT NULL COMMENT '旧表语义键：projects/tasks/milestones/schedule/roster/procurement/duty',
    legacy_id    VARCHAR(64)  NOT NULL COMMENT '旧记录 id，飞书 record_id',
    target_table VARCHAR(64)  NOT NULL COMMENT '新表名，如 foray_task',
    target_id    BIGINT       NOT NULL COMMENT '新表主键',
    batch_no     VARCHAR(32)  NOT NULL COMMENT '迁移批次号，便于按批回滚',
    checksum     CHAR(64)     NOT NULL COMMENT '旧记录规范化 JSON 的 sha256，用于漂移检测',
    creator      VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater      VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_table_legacy (legacy_table, legacy_id),
    KEY idx_target (target_table, target_id),
    KEY idx_batch (batch_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 旧飞书记录 id 到新主键的映射';

-- -------------------------------------------------------------------------------------
-- 2. 迁移与数据质量问题 foray_migration_issue
--
--    一条 issue = 一行旧记录在某张表上的一处问题。kind 取值见 ForayMigrationIssueKind：
--    user_unmatched（人员匹配不上）/ invalid_link（关联失效）/ unknown_enum（未知枚举）/
--    checksum_drift（源数据漂移）/ row_count_mismatch（行数不守恒）/ amount_mismatch（金额不符）/
--    data_issue（旧系统本来就标记的脏数据）/ dropped（人工确认后不迁移）。
--
--    resolved 是迁移收口的唯一判据：plan.md 阶段 4 的出口条件「差异清单为空或已逐条签认」，
--    在库里就是 SELECT count(*) FROM foray_migration_issue WHERE resolved = b'0' 等于 0。
--
--    (legacy_table, legacy_id, kind) 不做唯一键：同一条旧记录可能同时缺负责人又枚举非法，
--    两个 issue 都要留痕。重复跑迁移时由服务层按同样的三元组做「已存在则 update」。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_migration_issue (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    batch_no     VARCHAR(32)  NOT NULL COMMENT '迁移批次号',
    legacy_table VARCHAR(32)  NOT NULL COMMENT '旧表语义键',
    legacy_id    VARCHAR(64)  NULL DEFAULT NULL COMMENT '旧记录 id；整表级问题（行数不守恒）可为空',
    target_table VARCHAR(64)  NULL DEFAULT NULL COMMENT '受影响的新表名',
    target_id    BIGINT       NULL DEFAULT NULL COMMENT '受影响的新记录主键',
    kind         VARCHAR(32)  NOT NULL COMMENT '问题类型，见 ForayMigrationIssueKind',
    detail       VARCHAR(1000) NULL DEFAULT NULL COMMENT '问题细节：原始值、找不到的人名、差异计数等',
    resolved     BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否已人工处理',
    resolve_note VARCHAR(500) NULL DEFAULT NULL COMMENT '人工处理说明（绑定到谁、为什么丢弃）',
    creator      VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater      VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_migration_issue_batch (batch_no, legacy_table),
    KEY idx_foray_migration_issue_kind (kind, resolved),
    KEY idx_foray_migration_issue_legacy (legacy_table, legacy_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 迁移与数据质量问题清单';

-- -------------------------------------------------------------------------------------
-- 3. 迁移批次 foray_migration_batch
--
--    一张旧表一次迁移 = 一条批次行。前后计数（source_count / success_count / dropped_count）
--    是「行数守恒」这条校验的落点：
--      success_count + dropped_count = source_count
--    第二次跑同一份样本时，success_count 仍等于源行数（全部走 update 分支），
--    而 inserted_count 必须为 0 —— 这就是「幂等」的可观察证据。
--
--    status：1 进行中 / 2 成功 / 3 失败（整表回滚，业务表不留半张表）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_migration_batch (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    batch_no       VARCHAR(32)  NOT NULL COMMENT '迁移批次号',
    legacy_table   VARCHAR(32)  NOT NULL COMMENT '旧表语义键',
    target_table   VARCHAR(64)  NOT NULL COMMENT '新表名',
    source_count   INT          NOT NULL DEFAULT 0 COMMENT '旧导出里的记录数',
    success_count  INT          NOT NULL DEFAULT 0 COMMENT '成功映射的记录数',
    dropped_count  INT          NOT NULL DEFAULT 0 COMMENT '人工确认不迁移的记录数',
    inserted_count INT          NOT NULL DEFAULT 0 COMMENT '本次新插入的业务行数（第二次跑必须为 0）',
    updated_count  INT          NOT NULL DEFAULT 0 COMMENT '本次走 update 分支的行数',
    before_rows    BIGINT       NULL               COMMENT '迁移前目标表行数（空跑也量，用于证明没有重复插入）',
    after_rows     BIGINT       NULL               COMMENT '迁移后目标表行数（空跑也量）',
    issue_count    INT          NOT NULL DEFAULT 0 COMMENT '本次登记的 issue 数',
    status         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 进行中 / 2 成功 / 3 失败',
    detail         VARCHAR(1000) NULL DEFAULT NULL COMMENT '失败原因或校验摘要',
    started_at     DATETIME(3)  NOT NULL COMMENT '开始时间',
    finished_at    DATETIME(3)  NULL DEFAULT NULL COMMENT '结束时间',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_batch_table (batch_no, legacy_table),
    KEY idx_foray_migration_batch_started (started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 迁移批次记录';