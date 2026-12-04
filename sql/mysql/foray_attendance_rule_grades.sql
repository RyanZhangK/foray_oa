-- 字符集：必须显式 SET NAMES utf8mb4。
-- 少了这一行，`mysql < 本文件` 会按服务器/客户端默认字符集解读 UTF-8 字节，
-- 中文会被二次编码成「æ—¥ç¨‹」这类乱码写进库，且事后无论怎么读都是坏的。
--
-- 注意：本文件所有「中文注释 / 中文文案」的 DDL 语句，一律先 SET NAMES utf8mb4;
--      再经 PREPARE ... EXECUTE 执行。原因：动态 SQL 字符串在连接字符集不是 utf8mb4
--      时会被二次编码（历史事故：foray_attendance_* 的 deleted 列注释就是「æ˜¯å¦…」）。
SET NAMES utf8mb4;

-- =====================================================================================
-- Foray OA · attendance 模块 · 考勤阈值分级（Per-Grade Attendance Threshold）迁移脚本
--
-- 设计规格：docs/dev/threshold-grades-spec.md（§3.2 快照字段 / §4 档位模型 / §8 迁移验收）
--
-- 本次变更：
--   1) foray_attendance_rule 加三列：grade / applies_to / priority（§4.1）
--   2) 新表 foray_attendance_rule_target：档位挂靠用户 / 部门（§4.2）
--   3) foray_attendance_weekly_summary 加一列 base_required_minutes_per_week（§3.2）
--   4) 修正达标口径文案：`>` → `>=`（规则列注释 + id=1 种子 remark）
--   5) 补示例档位种子：rookie / manager / long_leave（不覆盖 id=1 默认档）
--
-- 可重复执行：
--   MySQL 8.0 不支持 `ADD COLUMN IF NOT EXISTS`，因此每个 DDL 都先查
--   information_schema 再用 `SET @ddl := IF(...)` + PREPARE 分支执行，已存在时退回 `DO 0`。
--   脚本可以反复执行，不会报错，也不会产生重复行（种子用 INSERT IGNORE + 唯一键）。
--
--   重要：本脚本不要用 `pymysql`/`go-sql-driver` 之类「多语句一次提交」的客户端执行——
--   存储态 PREPARE 是会话级对象，分片提交会报 stmt 不存在。请用 `mysql < 本文件`。
-- =====================================================================================


-- =====================================================================================
-- UP（迁移）
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. foray_attendance_rule 加档位三维度（§4.1）
--    加列本身不涉及中文注释；但「修正口径文案」一步要改列注释（含中文），
--    所以改注释也走 PREPARE，保证连接字符集正确。
--
--    列同时会加进上面的 CREATE TABLE IF NOT EXISTS 定义里，新库直接建表即带三列，
--    下面的 ALTER 分支对「已经带三列的新库」是空操作（DO 0），不冲突。
-- -------------------------------------------------------------------------------------

-- 1.1 grade
SET @grade_exists := (SELECT COUNT(1)
                      FROM information_schema.COLUMNS
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'foray_attendance_rule'
                        AND COLUMN_NAME = 'grade');
SET @ddl := IF(@grade_exists = 0,
               'ALTER TABLE `foray_attendance_rule` ADD COLUMN `grade` varchar(32) NOT NULL DEFAULT ''default'' COMMENT ''档位键：稳定的英文标识，如 default/rookie/manager/long_leave'' AFTER `required_minutes_per_week`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 1.2 applies_to
SET @applies_to_exists := (SELECT COUNT(1)
                           FROM information_schema.COLUMNS
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule'
                             AND COLUMN_NAME = 'applies_to');
SET @ddl := IF(@applies_to_exists = 0,
               'ALTER TABLE `foray_attendance_rule` ADD COLUMN `applies_to` varchar(16) NOT NULL DEFAULT ''ALL'' COMMENT ''适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门'' AFTER `grade`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 1.3 priority
SET @priority_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_rule'
                           AND COLUMN_NAME = 'priority');
SET @ddl := IF(@priority_exists = 0,
               'ALTER TABLE `foray_attendance_rule` ADD COLUMN `priority` int NOT NULL DEFAULT 0 COMMENT ''同用户命中多档时优先级，大者优先；同优先级按时长取最大'' AFTER `applies_to`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 2. 新表：档位挂靠（§4.2）
--    applies_to='USERS' 时只认 target_type='USER'；'DEPTS' 时只认 'DEPT'（应用层保证，不加外键）。
--    唯一键带 deleted：与 foray_attendance_leave 同样的理由——逻辑删除的表，
--    唯一键不含 deleted 时「删掉再挂同一个」会撞残留旧行。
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
    UNIQUE INDEX `uk_rule_target` (`tenant_id`, `rule_id`, `target_type`, `target_id`, `deleted`) USING BTREE,
    INDEX `idx_target` (`tenant_id`, `target_type`, `target_id`) USING BTREE,
    INDEX `idx_rule_target_rule` (`tenant_id`, `rule_id`) USING BTREE
) ENGINE = InnoDB
  AUTO_INCREMENT = 1
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '考勤规则档位挂靠';

-- -------------------------------------------------------------------------------------
-- 3. foray_attendance_weekly_summary 加 base_required_minutes_per_week（§3.2）
--    语义区别（务必别当成重复字段）：
--      base_required_minutes_per_week = 档位原值，未按请假折算，例如 1800；
--      required_minutes_per_week      = 本周实际适用阈值，已按请假折算，例如请 1 天 → 1440。
--    历史行该列为 NULL，读侧回落 required_minutes_per_week。
-- -------------------------------------------------------------------------------------
SET @base_req_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_weekly_summary'
                           AND COLUMN_NAME = 'base_required_minutes_per_week');
SET @ddl := IF(@base_req_exists = 0,
               'ALTER TABLE `foray_attendance_weekly_summary` ADD COLUMN `base_required_minutes_per_week` int DEFAULT NULL COMMENT ''档位原值（未按请假折算）；NULL 表示历史行，读侧回落 required_minutes_per_week。注意：required_minutes_per_week 是本周实际适用的阈值（已按请假折算），本列只是它的折算前原值，两者不是重复字段'' AFTER `required_minutes_per_week`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 4. 修正达标口径文案：`>` → `>=`
--    4.1 规则表列注释（存量库里的旧注释是「周出勤要求（分钟），严格大于才达标」）
--    4.2 id=1 种子 remark（旧文案「默认周出勤要求：严格大于 30 小时」）
--    UPDATE 是幂等的：已经是新文案时再执行只是写回同样的值。
-- -------------------------------------------------------------------------------------
SET @ddl := 'ALTER TABLE `foray_attendance_rule` MODIFY COLUMN `required_minutes_per_week` int NOT NULL DEFAULT 1800 COMMENT ''周出勤要求（分钟），大于等于（>=）才达标''';
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `foray_attendance_rule`
SET `remark` = REPLACE(`remark`, '严格大于', '不少于')
WHERE `remark` LIKE '%严格大于%';

-- -------------------------------------------------------------------------------------
-- 5. 种子档位（只补示例，不覆盖 id=1）
--    id=1 的默认档由 foray_attendance.sql 负责（并已按新口径改文案），这里只补 2/3/4。
--    挂靠关系（foray_attendance_rule_target）不在这里造数据：挂谁、挂哪个部门是运营决定，
--    仓库里硬编码用户 id 只会在别的环境挂错人。请走规则管理接口维护。
--
--    【tenant_id 必须写成 1，不能写 0】这条踩过一次：写 0 的档位不属于任何真实租户，
--    而档位解析的第一级候选集是「本租户 status=0 且命中 ALL/USERS/DEPTS 的规则」
--    （框架自动拼 tenant_id = 当前租户，当前租户是 1），于是 tenant_id=0 的 USERS/DEPTS 档位
--    在正常登录态下永远进不了候选集，只有「退全局档」那一步（selectDefaultGlobalRule，
--    SQL 里写死 tenant_id=0 且 applies_to='ALL'）能读到它们——结果是 manager/long_leave
--    两条挂靠档位形同不存在。tenant_id=0 只留给「全局兜底 ALL 档」这一个特殊语义。
--
--    【long_leave 的 0 分钟已改为 1】契约 @Min(1) 与「0 分钟」互相打架：0 分钟档在管理端
--    保存即被校验拒掉（能看不能改）。而「长期请假不作考核」这件事本来就不该由 0 阈值表达——
--    真正的实现是请假折算把阈值折到 0（整周请假 → effectiveMinutesOf 返回 0 → 自动达标）。
--    所以这里保留档位形态但是最小值 1，语义是「形式上不作考核，实际达标与否由请假折算决定」。
-- -------------------------------------------------------------------------------------
INSERT IGNORE INTO `foray_attendance_rule` (`id`, `name`, `required_minutes_per_week`, `grade`, `applies_to`, `priority`,
                                            `status`, `remark`, `creator`, `updater`, `tenant_id`)
VALUES (2, '新队员', 1800, 'rookie', 'ALL', 0, 0,
        '新队员磨合期档位：周出勤不少于 30 小时；入队后把新人挂到本档（applies_to 改 USERS 后挂用户）', 'system', 'system', 1),
       (3, '管理层', 1500, 'manager', 'USERS', 10, 0,
        '管理岗档位：周出勤不少于 25 小时；applies_to=USERS，挂靠名单见 foray_attendance_rule_target', 'system', 'system', 1),
       (4, '长期请假', 1, 'long_leave', 'USERS', 20, 0,
        '长期请假/外派档位：挂上本档的人不作实质考核（阈值取下限 1 分钟，达标与否实际由请假折算决定）', 'system', 'system', 1);

-- 5.1 修正已按旧脚本执行过的库：把租户 0 的示例档位搬到租户 1（幂等）
--     旧脚本把 2/3/4 写成了 tenant_id=0，导致它们在正常登录态下不参与档位解析。
--     id=1 是全局默认档，语义正确，不动它。
UPDATE `foray_attendance_rule` SET `tenant_id` = 1 WHERE `tenant_id` = 0 AND `id` IN (2, 3, 4);
UPDATE `foray_attendance_rule` SET `required_minutes_per_week` = 1
WHERE `grade` = 'long_leave' AND `required_minutes_per_week` = 0;


-- =====================================================================================
-- DOWN（回滚）
--
-- 回滚前注意：
--   * 若服务端代码（ForayAttendanceRuleDO 等）已经上线并读写新增列，回滚 SQL 必须与
--     回滚 jar 同步进行，否则报 Unknown column。
--   * 回滚会丢掉 foray_attendance_rule_target 的全部挂靠与 3 个示例档位（id=2/3/4）。
--     若已有真实档位数据，请先 mysqldump 这两张表（备份见验收报告）。
--   * 回滚不改 required_minutes_per_week 的列注释文案、不改 id=1 的 remark：
--     达标口径 `>=` 是业务决策，回滚 SQL 只撤结构，不撤口径。
--   * ON DELETE 顺序：先删子表再删父表列。
-- =====================================================================================

-- DOWN ---------------------------------------------- 1. 删示例档位（一并清掉其挂靠）
--   挂靠表可能已经被上一轮回滚删掉，所以对它的 DELETE 也走存在性分支：
--   回滚段本身也要可重复执行（回滚两次不能报 ERROR 1146）。
SET @target_tbl_exists := (SELECT COUNT(1)
                           FROM information_schema.TABLES
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule_target');
SET @ddl := IF(@target_tbl_exists > 0,
               'DELETE FROM `foray_attendance_rule_target` WHERE `rule_id` IN (2, 3, 4)',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DELETE FROM `foray_attendance_rule` WHERE `id` IN (2, 3, 4);

-- DOWN ---------------------------------------------- 2. 删挂靠表
DROP TABLE IF EXISTS `foray_attendance_rule_target`;

-- DOWN ---------------------------------------------- 3. 规则表去掉三列
SET @grade_exists := (SELECT COUNT(1)
                      FROM information_schema.COLUMNS
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'foray_attendance_rule'
                        AND COLUMN_NAME = 'grade');
SET @ddl := IF(@grade_exists > 0, 'ALTER TABLE `foray_attendance_rule` DROP COLUMN `grade`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @applies_to_exists := (SELECT COUNT(1)
                           FROM information_schema.COLUMNS
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule'
                             AND COLUMN_NAME = 'applies_to');
SET @ddl := IF(@applies_to_exists > 0, 'ALTER TABLE `foray_attendance_rule` DROP COLUMN `applies_to`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @priority_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_rule'
                           AND COLUMN_NAME = 'priority');
SET @ddl := IF(@priority_exists > 0, 'ALTER TABLE `foray_attendance_rule` DROP COLUMN `priority`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- DOWN ---------------------------------------------- 4. 快照表去掉折算原值列
SET @base_req_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_weekly_summary'
                           AND COLUMN_NAME = 'base_required_minutes_per_week');
SET @ddl := IF(@base_req_exists > 0,
               'ALTER TABLE `foray_attendance_weekly_summary` DROP COLUMN `base_required_minutes_per_week`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- DOWN 结束