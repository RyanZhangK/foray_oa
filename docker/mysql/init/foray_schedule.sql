-- 字符集：必须显式 SET NAMES utf8mb4。
-- 少了这一行，`mysql < 本文件` 会按服务器/客户端默认字符集解读 UTF-8 字节，
-- 中文会被二次编码成「æ—¥ç¨‹」这类乱码写进库，且事后无论怎么读都是坏的。
SET NAMES utf8mb4;

-- ============================================================================
-- foray_oa 日程模块（Schedule）
-- 需求：docs/dev/demand/backend.md 第 3 节 —— 纯时间语义 + 提醒外挂
--
-- 设计要点（不要"顺手"改掉）：
-- 1. 主表 foray_schedule 上【没有】任何 notify / remind / alert 字段。
--    是否提醒、提醒几次、发没发成功，全部落在 foray_schedule_reminder。
--    这样改期只需要重建提醒行，不会出现"日程时间改了、提醒开关还在老时间上"。
-- 2. 时间一律用 DATETIME，不用 DATE：
--    纯日期（precision=1）的日程在落库时被规范成 start_time=当日 00:00 / end_time=当日 23:59，
--    时刻型（precision=2）直接用真实时刻。这样"按时间范围查重叠"只有一套 SQL，
--    不必按精度写两套分支。"纯日期截止取次日 00:00"的语义由 Java 侧
--    ForayDueRule.dueBoundary 统一负责，不靠数据库默认值。
-- 3. 可见性/可写性靠参与人表 foray_schedule_participant：
--    role 1=负责人、2=参与人、3=关注者；负责人与参与人可读，仅负责人可改。
-- 4. 提醒幂等靠三件套：唯一键 uk_schedule_advance（同日程同提前量只留一条）
--    + 状态机 pending(0) -> sending(1) -> sent(2)/failed(3) + Job 里的条件更新抢占
--    （UPDATE ... SET status=1 WHERE id=? AND status IN (0,3)，影响行数为 1 才算抢到）。
-- 5. 单组织部署（yudao.tenant.enable=false），tenant_id 统一默认 1；
--    逻辑删除用 deleted 位，唯一键里带上 deleted，保证"删除后可重建同键记录"。
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 日程主表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_schedule`
(
    `id`            bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `type`          tinyint       NOT NULL DEFAULT 1 COMMENT '类型：1 时间点 POINT；2 时间段 PERIOD',
    `name`          varchar(128)  NOT NULL COMMENT '名称/标题',
    `description`   varchar(1024)          DEFAULT NULL COMMENT '描述',
    `project_id`    bigint                 DEFAULT NULL COMMENT '关联项目编号（时间点任务也可挂项目），无项目为空',
    `start_time`    datetime      NOT NULL COMMENT '开始时间。纯日期时=当日 00:00；时间点类型时与 end_time 相同',
    `end_time`      datetime      NOT NULL COMMENT '结束时间。纯日期时=当日 23:59；时间点类型时与 start_time 相同',
    `all_day`       bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否整天（展示提示，语义以 precision 为准）',
    `precision`     tinyint       NOT NULL DEFAULT 2 COMMENT '时间精度：1 纯日期 DATE_ONLY；2 精确时刻 EXACT_TIME',
    `status`        tinyint       NOT NULL DEFAULT 1 COMMENT '状态：1 有效；2 已取消',
    `priority`      varchar(16)   NOT NULL DEFAULT 'NORMAL' COMMENT '优先级：LOW / NORMAL / HIGH / URGENT（与 DO 的 String 字段一致）',
    `owner_user_id` bigint                 DEFAULT NULL COMMENT '负责人用户编号（冗余自参与人 role=1，便于列表过滤与权限快判）',
    `sort`          int           NOT NULL DEFAULT 0 COMMENT '排序值（同组手工排序用）',
    `creator`       varchar(64)            DEFAULT '' COMMENT '创建者',
    `create_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)            DEFAULT '' COMMENT '更新者',
    `update_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       tinyint       NOT NULL DEFAULT 0 COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`     bigint        NOT NULL DEFAULT 1 COMMENT '租户编号（单组织固定 1）',
    PRIMARY KEY (`id`),
    KEY `idx_schedule_start_time` (`start_time`),
    KEY `idx_schedule_end_time` (`end_time`),
    KEY `idx_schedule_owner` (`owner_user_id`, `status`, `deleted`),
    KEY `idx_schedule_project` (`project_id`, `status`, `deleted`),
    KEY `idx_schedule_tenant_status` (`tenant_id`, `status`, `deleted`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='日程主表（纯时间语义，不承载提醒）';

-- ----------------------------------------------------------------------------
-- 2. 日程参与人表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_schedule_participant`
(
    `id`            bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `schedule_id`   bigint      NOT NULL COMMENT '日程编号',
    `user_id`       bigint      NOT NULL COMMENT '用户编号',
    `role`          tinyint     NOT NULL DEFAULT 2 COMMENT '角色：1 负责人；2 参与人；3 关注者',
    `primary_owner` bigint      NOT NULL DEFAULT 0 COMMENT '负责人标记：role=1 时写 schedule_id，否则写 0，配合唯一键防多负责人',
    `user_key`      varchar(64) NOT NULL COMMENT '成员键：schedule_id + "_" + user_id，配合 deleted 保证同日程同用户唯一',
    `creator`       varchar(64)          DEFAULT '' COMMENT '创建者',
    `create_time`   datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)          DEFAULT '' COMMENT '更新者',
    `update_time`   datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       tinyint     NOT NULL DEFAULT 0 COMMENT '是否删除（逻辑删除，0 否 1 是）',
    `tenant_id`     bigint      NOT NULL DEFAULT 1 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    -- user_key 参与唯一键：逻辑删除时 Mapper 会把 user_key 改写成「原值#时间戳#主键」，
    -- 「删掉再加同一个人」才不会撞键（MyBatis-Plus 逻辑删除只动 deleted 列，不足以让键唯一）。
    UNIQUE KEY `uk_participant_schedule_user` (`user_key`, `deleted`),
    KEY `idx_participant_schedule` (`schedule_id`, `deleted`),
    KEY `idx_participant_user` (`user_id`, `deleted`),
    KEY `idx_participant_primary_owner` (`primary_owner`, `deleted`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='日程参与人（可见性与可写性判定依据）';

-- ----------------------------------------------------------------------------
-- 3. 日程提醒表（外挂，主表不含 notify 字段）
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_schedule_reminder`
(
    `id`              bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `schedule_id`     bigint       NOT NULL COMMENT '日程编号',
    `advance_minutes` int          NOT NULL DEFAULT 0 COMMENT '提前分钟数（0=截止时刻当场提醒）',
    `trigger_time`    datetime     NOT NULL COMMENT '触发时刻 = 截止边界 - advance_minutes',
    `status`          tinyint      NOT NULL DEFAULT 0 COMMENT '状态：0 待发送；1 发送中；2 已发送；3 发送失败；4 已取消',
    `retry_count`     int          NOT NULL DEFAULT 0 COMMENT '已重试次数',
    `next_retry_time` datetime              DEFAULT NULL COMMENT '下次重试时刻（NULL 表示不再重试）',
    `last_error`      varchar(512)          DEFAULT NULL COMMENT '最近一次失败原因',
    `sent_time`       datetime              DEFAULT NULL COMMENT '实际发送成功时刻',
    `sequence_key`    varchar(64)  NOT NULL COMMENT '幂等键：schedule_id + "_" + advance_minutes',
    `creator`         varchar(64)           DEFAULT '' COMMENT '创建者',
    `create_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`         varchar(64)           DEFAULT '' COMMENT '更新者',
    `update_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         tinyint      NOT NULL DEFAULT 0 COMMENT '是否删除（逻辑删除，0 否 1 是）',
    `tenant_id`       bigint       NOT NULL DEFAULT 1 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_schedule_advance` (`sequence_key`, `deleted`),
    KEY `idx_reminder_due` (`status`, `trigger_time`),
    KEY `idx_reminder_retry` (`status`, `next_retry_time`),
    KEY `idx_reminder_schedule` (`schedule_id`, `deleted`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='日程提醒（Job 幂等投放，发送走 system 通知）';

-- ============================================================================
-- 附注（实现约束，改动前请先读）：
-- 1. deleted 用 tinyint 而非 bit：JdbcType.TINYINT 与 Boolean 的映射在 MySQL/H2 两侧一致，
--    唯一键 (user_key, deleted) 也不会因 NULL 语义失效（MyBatis-Plus @TableLogic 只会写 0/1）。
-- 2. 提醒状态流转只允许：
--    0 -> 1（Job 抢占，仅当 status IN (0,3)）
--    1 -> 2（发送成功，记 sent_time）
--    1 -> 3（发送失败，retry_count+1，写 next_retry_time）
--    3 -> 1（到 next_retry_time 后再次抢占）
--    0/3 -> 4（改期或取消日程时作废）
--    任何一步都以 "WHERE id=? AND status=?" 兜底，保证重复执行不会二次发送。
-- 3. 本文件不含 system_menu 权限种子（历史缺口），补偿脚本见
--    sql/mysql/foray_schedule_menu.sql，两文件可分别独立执行。
-- ============================================================================