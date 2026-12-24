-- 字符集：必须显式 SET NAMES utf8mb4。
-- 少了这一行，`mysql < 本文件` 会按服务器/客户端默认字符集解读 UTF-8 字节，
-- 中文会被二次编码成「æ—¥ç¨‹」这类乱码写进库，且事后无论怎么读都是坏的。
SET NAMES utf8mb4;
USE foray_oa;

-- =====================================================================================
-- Foray OA · attendance 模块（打卡 → 工时核算 → 出勤要求）
--
-- 设计要点（读代码前先读这三条）：
--   1) 幂等：全部 DDL 使用 CREATE TABLE IF NOT EXISTS，种子数据使用 INSERT IGNORE，
--      脚本可以反复执行，不会因重跑而报错或产生重复行。
--   2) 只追加：foray_attendance_weekly_summary 是"结算快照"，同一个人同一周可以有多个
--      calculation_version，旧版本永不 UPDATE / DELETE。(tenant_id, user_id, week_start_date,
--      calculation_version) 唯一，从数据库层保证"版本号不撞车"。
--   3) 口径可复现：punch_fingerprint 记录结算是基于哪一份「打卡 + 请假」事实算出来的。
--      事实没变 → 复用旧版本；事实变了 → 追加新版本。定时任务重复触发不会产生脏版本。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 打卡记录
--    client_request_id 是客户端生成的幂等键：弱网重发、用户狂点、网关重试都只会落一条。
--    corrected_from_id 指向被更正的原记录；更正不修改原记录（原记录置为作废），
--    这样历史快照的指纹永远可复现。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_punch`
(
    `id`                bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id`           bigint       NOT NULL COMMENT '用户编号（只来自登录态，永不接受入参）',
    `punch_time`        datetime     NOT NULL COMMENT '打卡时间（业务时区 Asia/Shanghai 的本地时间）',
    `punch_type`        tinyint      NOT NULL COMMENT '打卡类型：1-签到 2-签退',
    `source`            tinyint      NOT NULL DEFAULT 1 COMMENT '来源：1-网页 2-移动端 3-更正 4-导入',
    `device_id`         varchar(128)          DEFAULT NULL COMMENT '设备标识（可选）',
    `client_request_id` varchar(64)  NOT NULL COMMENT '客户端幂等键',
    `corrected_from_id` bigint                DEFAULT NULL COMMENT '被更正的原打卡编号',
    `correction_note`   varchar(255)          DEFAULT NULL COMMENT '更正说明',
    `status`            tinyint      NOT NULL DEFAULT 0 COMMENT '状态：0-正常 1-已作废',
    `creator`           varchar(64)           DEFAULT '' COMMENT '创建者',
    `create_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)           DEFAULT '' COMMENT '更新者',
    `update_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           tinyint       NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`         bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_punch_tenant_user_request` (`tenant_id`, `user_id`, `client_request_id`),
    KEY `idx_punch_tenant_user_time` (`tenant_id`, `user_id`, `punch_time`),
    KEY `idx_punch_tenant_time` (`tenant_id`, `punch_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤打卡记录';

-- -------------------------------------------------------------------------------------
-- 2. 考勤规则（阈值唯一来源，一行一个「档位」）
--    纯函数只接收 required_minutes_per_week 参数；代码里的 1800 仅作"连规则行都没有"时的兜底。
--    查询顺序：本租户启用规则 → tenant_id=0 的全局默认规则 → 代码常量并告警。
--
--    档位模型（docs/dev/threshold-grades-spec.md §4.1）：
--      grade      档位键，稳定英文标识（default/rookie/manager/long_leave）
--      applies_to 适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门
--      priority   同用户命中多档时的优先级，大者优先；同优先级按时长取最大
--                  （挂靠名单在 foray_attendance_rule_target）
--    达标口径：>=（大于等于）才达标，不是严格大于。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_rule`
(
    `id`                         bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name`                       varchar(64) NOT NULL COMMENT '规则名称',
    `required_minutes_per_week`  int         NOT NULL DEFAULT 1800 COMMENT '周出勤要求（分钟），大于等于（>=）才达标',
    `grade`                      varchar(32) NOT NULL DEFAULT 'default' COMMENT '档位键：稳定的英文标识，如 default/rookie/manager/long_leave',
    `applies_to`                 varchar(16) NOT NULL DEFAULT 'ALL' COMMENT '适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门',
    `priority`                   int         NOT NULL DEFAULT 0 COMMENT '同用户命中多档时优先级，大者优先；同优先级按时长取最大',
    `status`                     tinyint     NOT NULL DEFAULT 0 COMMENT '状态：0-启用 1-停用',
    `remark`                     varchar(255)         DEFAULT NULL COMMENT '备注',
    `creator`                    varchar(64)          DEFAULT '' COMMENT '创建者',
    `create_time`                datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)          DEFAULT '' COMMENT '更新者',
    `update_time`                datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    tinyint      NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`                  bigint      NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_rule_tenant` (`tenant_id`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤规则表';

-- -------------------------------------------------------------------------------------
-- 2.1 规则档位挂靠（spec §4.2）
--    applies_to='USERS' 时看 target_type='USER' 的行；'DEPTS' 时看 'DEPT'。
--    部门按子树匹配（用户 deptId 的任一祖先被挂靠即命中），由服务层展开，不加外键。
--    【物理删除，唯一键不含 deleted】初版把 deleted 放进了 uk_rule_target，结果同一个目标
--    「加 → 删 → 加 → 删」到第二次删除时撞键（deleted 只有 0/1，两条删除行必然同键）。
--    本表是纯关联关系，没有审计价值，改为物理删除；唯一键 (tenant_id, rule_id, target_type,
--    target_id) 天然成立，删掉就能重新加。列定义保留 deleted 只为兼容滚动发布期间的旧 jar。
--    存量库的结构修正（删旧索引 → 清 deleted=1 残留行 → 建新索引）见
--    sql/mysql/foray_attendance_rule_grades.sql 的 2.1 段。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_rule_target`
(
    `id`          bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `rule_id`     bigint      NOT NULL COMMENT '规则（档位）编号',
    `target_type` varchar(16) NOT NULL COMMENT '挂靠类型：USER 用户 / DEPT 部门',
    `target_id`   bigint      NOT NULL COMMENT '用户编号或部门编号',
    `tenant_id`   bigint      NOT NULL DEFAULT 1 COMMENT '租户编号，单组织固定 1',
    `creator`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '创建者',
    `create_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '更新者',
    `update_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_rule_target` (`tenant_id`, `rule_id`, `target_type`, `target_id`) USING BTREE,
    INDEX `idx_target` (`tenant_id`, `target_type`, `target_id`) USING BTREE,
    INDEX `idx_rule_target_rule` (`tenant_id`, `rule_id`) USING BTREE
) ENGINE = InnoDB
  AUTO_INCREMENT = 1
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '考勤规则档位挂靠（物理删除）';

-- -------------------------------------------------------------------------------------
-- 3. 周结算快照（只追加）
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_weekly_summary`
(
    `id`                         bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id`                    bigint        NOT NULL COMMENT '用户编号',
    `week_start_date`            date          NOT NULL COMMENT '考勤周起始日（固定周一）',
    `week_end_date`              date          NOT NULL COMMENT '考勤周结束日（周日）',
    `calculation_version`        int           NOT NULL DEFAULT 1 COMMENT '计算版本号，从 1 递增',
    `rule_id`                    bigint        NOT NULL DEFAULT 0 COMMENT '采用的考勤规则编号；0 = 规则表为空时用的内置兜底规则（哨兵，便于快照追溯）',
    `required_minutes_per_week`  int           NOT NULL COMMENT '本周实际适用的出勤要求（分钟，快照；已按请假折算）',
    `base_required_minutes_per_week` int      DEFAULT NULL COMMENT '档位原值（未按请假折算）；NULL 表示历史行，读侧回落 required_minutes_per_week。注意：required_minutes_per_week 是本周实际适用的阈值（已按请假折算），本列只是它的折算前原值，两者不是重复字段',
    `worked_minutes`             int           NOT NULL DEFAULT 0 COMMENT '本周工时合计（分钟）',
    `worked_hours`               decimal(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '本周工时合计（小时，4 位小数）',
    `anomaly_minutes`            int           NOT NULL DEFAULT 0 COMMENT '异常工时（分钟）',
    `anomaly_days`               int           NOT NULL DEFAULT 0 COMMENT '异常天数',
    `leave_days`                 int           NOT NULL DEFAULT 0 COMMENT '请假天数',
    `on_leave`                   bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否整周请假',
    `met_required`               bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否达标',
    `punch_fingerprint`          varchar(64)   NOT NULL COMMENT '打卡+请假指纹（SHA-256）',
    `settlement_source`          tinyint       NOT NULL DEFAULT 1 COMMENT '结算来源：1-定时任务 2-手动',
    `creator`                    varchar(64)            DEFAULT '' COMMENT '创建者',
    `create_time`                datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)            DEFAULT '' COMMENT '更新者',
    `update_time`                datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    tinyint        NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`                  bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_summary_tenant_user_week_version` (`tenant_id`, `user_id`, `week_start_date`, `calculation_version`),
    KEY `idx_summary_tenant_week` (`tenant_id`, `week_start_date`),
    KEY `idx_summary_user_week` (`user_id`, `week_start_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤周结算快照（只追加，不修改历史）';

-- -------------------------------------------------------------------------------------
-- 4. 结算逐日明细（与 summary 同版本，固定 7 行）
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_day_row`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `summary_id`       bigint         NOT NULL COMMENT '周结算快照编号',
    `user_id`          bigint         NOT NULL COMMENT '用户编号',
    `work_date`        date           NOT NULL COMMENT '工作日',
    `worked_hours`     decimal(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '当日工时（小时）',
    `worked_seconds`   int            NOT NULL DEFAULT 0 COMMENT '当日工时（秒）',
    `anomaly_sessions` int            NOT NULL DEFAULT 0 COMMENT '未闭合会话数（异常）',
    `first_check_in_at`  datetime              DEFAULT NULL COMMENT '当日首次签到',
    `last_check_out_at`  datetime              DEFAULT NULL COMMENT '当日最后签退',
    `creator`          varchar(64)             DEFAULT '' COMMENT '创建者',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)             DEFAULT '' COMMENT '更新者',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          tinyint         NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`        bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_day_row_tenant_summary_date` (`tenant_id`, `summary_id`, `work_date`),
    KEY `idx_day_row_user_date` (`user_id`, `work_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤周结算逐日明细';

-- -------------------------------------------------------------------------------------
-- 5. 请假（一天一行）
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_leave`
(
    `id`         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id`    bigint       NOT NULL COMMENT '用户编号（只来自登录态）',
    `leave_date` date         NOT NULL COMMENT '请假日期（一天一行）',
    `leave_kind` tinyint      NOT NULL DEFAULT 1 COMMENT '请假类型：1-事假 2-病假 3-公出 4-其他',
    `reason`     varchar(255)          DEFAULT NULL COMMENT '请假事由',
    `creator`    varchar(64)           DEFAULT '' COMMENT '创建者',
    `create_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`    varchar(64)           DEFAULT '' COMMENT '更新者',
    `update_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`    tinyint       NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    -- 必须带上 deleted：请假是逻辑删除，若唯一键不含 deleted，
    -- 「删掉再请同一天」会撞上残留的 (tenant_id,user_id,leave_date) 旧行而 500。
    UNIQUE KEY `uk_leave_tenant_user_date` (`tenant_id`, `user_id`, `leave_date`, `deleted`),
    KEY `idx_leave_tenant_date` (`tenant_id`, `leave_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤请假记录';

-- -------------------------------------------------------------------------------------
-- 6. 值日安排
--    duty_date 与 weekday 二选一：按日期排（一次性）或按星期排（每周循环）。
--    唯一性由服务层保证——MySQL 唯一索引对 NULL 不生效，两个可空列的组合无法靠索引兜底。
--    查询规则：某天若存在"按日期"安排，则以它为准；否则回落到"按星期"的安排。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_duty`
(
    `id`         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `duty_date`  date                  DEFAULT NULL COMMENT '值日日期（按日期排班时填写）',
    `weekday`    tinyint               DEFAULT NULL COMMENT '星期几：1-周一 ... 7-周日（按星期排班时填写）',
    `user_id`    bigint       NOT NULL COMMENT '值日人编号',
    `sort`       int          NOT NULL DEFAULT 0 COMMENT '排序（同日多人时按此顺序）',
    `duty_key`   varchar(32)  NOT NULL COMMENT '去重键：D-日期 或 W-星期（MySQL 唯一索引对 NULL 不生效，故归一化）',
    `remark`     varchar(255)          DEFAULT NULL COMMENT '备注',
    `creator`    varchar(64)           DEFAULT '' COMMENT '创建者',
    `create_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`    varchar(64)           DEFAULT '' COMMENT '更新者',
    `update_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`    tinyint       NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_duty_tenant_key_user` (`tenant_id`, `duty_key`, `user_id`, `deleted`),
    KEY `idx_duty_tenant_date` (`tenant_id`, `duty_date`),
    KEY `idx_duty_tenant_weekday` (`tenant_id`, `weekday`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤值日安排';

-- -------------------------------------------------------------------------------------
-- 7. 结算批次日志（每次结算留一行，哪怕 0 人）
--    "Job 跑了但没数据"和"Job 根本没跑"必须能从这张表区分开。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_attendance_settlement_log`
(
    `id`               bigint   NOT NULL AUTO_INCREMENT COMMENT '编号',
    `week_start_date`  date     NOT NULL COMMENT '结算的考勤周起始日',
    `trigger_source`   tinyint  NOT NULL DEFAULT 1 COMMENT '触发来源：1-定时任务 2-手动',
    `user_total`       int      NOT NULL DEFAULT 0 COMMENT '参与结算人数',
    `created_versions` int      NOT NULL DEFAULT 0 COMMENT '新增版本数',
    `reused_versions`  int      NOT NULL DEFAULT 0 COMMENT '复用版本数',
    `failed_user_ids`  varchar(1024)     DEFAULT NULL COMMENT '失败用户编号（逗号分隔）',
    `start_time`       datetime NOT NULL COMMENT '开始时间',
    `end_time`         datetime          DEFAULT NULL COMMENT '结束时间',
    `creator`          varchar(64)       DEFAULT '' COMMENT '创建者',
    `create_time`      datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)       DEFAULT '' COMMENT '更新者',
    `update_time`      datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          tinyint   NOT NULL DEFAULT 0  COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`        bigint   NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_settlement_log_tenant_week` (`tenant_id`, `week_start_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='考勤周结算批次日志';

-- -------------------------------------------------------------------------------------
-- 8. 兼容已存在的老表：duty_key 与唯一索引是后加的（L4），老库直接重跑本脚本也要能补上。
--    先查 information_schema 再动态执行，保证脚本可重复执行。
-- -------------------------------------------------------------------------------------
SET @duty_key_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_duty'
                           AND COLUMN_NAME = 'duty_key');
SET @ddl := IF(@duty_key_exists = 0,
               'ALTER TABLE `foray_attendance_duty` ADD COLUMN `duty_key` varchar(32) NOT NULL DEFAULT '''' COMMENT ''去重键：D-日期 或 W-星期'' AFTER `sort`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
UPDATE `foray_attendance_duty`
SET `duty_key` = IF(`duty_date` IS NOT NULL, CONCAT('D-', DATE_FORMAT(`duty_date`, '%Y-%m-%d')), CONCAT('W-', `weekday`))
WHERE `duty_key` = '';

SET @duty_uk_exists := (SELECT COUNT(1)
                        FROM information_schema.STATISTICS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'foray_attendance_duty'
                          AND INDEX_NAME = 'uk_duty_tenant_key_user');
SET @ddl := IF(@duty_uk_exists = 0,
               'ALTER TABLE `foray_attendance_duty` ADD UNIQUE KEY `uk_duty_tenant_key_user` (`tenant_id`, `duty_key`, `user_id`, `deleted`)',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 种子数据：全局默认规则（tenant_id = 0）：每周不少于 1800 分钟（30 小时）才算达标。
-- id 固定为 1，配合 INSERT IGNORE 保证重复执行不产生新行。
-- 档位键统一写在 grade 列里；例：rookie / manager / long_leave 见
-- sql/mysql/foray_attendance_rule_grades.sql。
-- -------------------------------------------------------------------------------------
INSERT IGNORE INTO `foray_attendance_rule` (`id`, `name`, `required_minutes_per_week`, `grade`, `applies_to`, `priority`,
                                            `status`, `remark`, `creator`, `updater`, `tenant_id`)
VALUES (1, 'default', 1800, 'default', 'ALL', 0, 0, '默认周出勤要求：不少于 30 小时', 'system', 'system', 0);

-- -------------------------------------------------------------------------------------
-- 菜单与按钮权限（M1）：模块里每个 @PreAuthorize 权限点都必须在这里有对应行，
-- 否则管理后台「角色 - 菜单」里勾不出这些权限，接口就永远 403。
-- 父菜单 id 从 3000 起（本模块独占号段），INSERT IGNORE 保证重复执行不新增行。
-- 平台若已有「考勤」父菜单，只需把这些行的 parent_id 改挂过去，权限标识保持不变。
-- -------------------------------------------------------------------------------------
INSERT IGNORE INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                                  `component`, `component_name`, `status`, `visible`, `keep_alive`,
                                  `always_show`, `creator`, `updater`, `deleted`)
VALUES (3000, '考勤管理', '', 1, 60, 0, 'foray-attendance', 'ep:calendar', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3001, '我的打卡', '', 2, 1, 3000, 'punch', 'ep:clock', 'foray/attendance/punch/index', 'ForayAttendancePunch', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3010, '打卡签到', 'foray:attendance:punch:create', 3, 1, 3001, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3011, '打卡查询（本人）', 'foray:attendance:punch:query', 3, 2, 3001, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3012, '打卡更正', 'foray:attendance:punch:correct', 3, 3, 3001, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3013, '打卡管理（全员）', 'foray:attendance:punch:manage', 3, 4, 3001, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3002, '请假登记', '', 2, 2, 3000, 'leave', 'ep:date', 'foray/attendance/leave/index', 'ForayAttendanceLeave', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3020, '登记请假', 'foray:attendance:leave:create', 3, 1, 3002, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3021, '请假查询（本人）', 'foray:attendance:leave:query', 3, 2, 3002, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3022, '删除请假', 'foray:attendance:leave:delete', 3, 3, 3002, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3023, '请假管理（全员）', 'foray:attendance:leave:manage', 3, 4, 3002, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3003, '值日安排', '', 2, 3, 3000, 'duty', 'ep:brush', 'foray/attendance/duty/index', 'ForayAttendanceDuty', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3030, '登记值日', 'foray:attendance:duty:create', 3, 1, 3003, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3031, '值日查询', 'foray:attendance:duty:query', 3, 2, 3003, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3032, '删除值日', 'foray:attendance:duty:delete', 3, 3, 3003, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3004, '周结算', '', 2, 4, 3000, 'week', 'ep:data-line', 'foray/attendance/week/index', 'ForayAttendanceWeek', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3040, '周结算查询（本人）', 'foray:attendance:week:query', 3, 1, 3004, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3041, '周结算管理', 'foray:attendance:week:manage', 3, 2, 3004, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3042, '触发结算', 'foray:attendance:week:settle', 3, 3, 3004, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3043, '全队周结算查看/成员考勤查看', 'foray:attendance:week:team:query', 3, 4, 3004, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3005, '考勤规则', '', 2, 5, 3000, 'rule', 'ep:setting', 'foray/attendance/rule/index', 'ForayAttendanceRule', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3050, '规则查询', 'foray:attendance:rule:query', 3, 1, 3005, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (3051, '规则修改', 'foray:attendance:rule:update', 3, 2, 3005, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0');
