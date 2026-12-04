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
--      唯一键 uk_rule_target = (tenant_id, rule_id, target_type, target_id)，<b>不含 deleted</b>；
--      该表改物理删除（见 2.1 与 2.2 的说明）。
--   3) foray_attendance_weekly_summary 加一列 base_required_minutes_per_week（§3.2）
--   4) 修正达标口径文案：`>` → `>=`（规则列注释 + id=1 种子 remark）
--   5) 补示例档位种子：rookie / manager / long_leave（不覆盖 id=1 默认档）
--
-- 可重复执行：
--   MySQL 8.0 不支持 `ADD COLUMN IF NOT EXISTS`，因此每个 DDL 都先查
--   information_schema 再用 `SET @ddl := IF(...)` + PREPARE 分支执行，已存在时退回 `DO 0`。
--   注意：`SET @ddl := IF(...)` 一律写成**单行**。分三行写（各参数独占一行）时，
--   `mysql` 客户端会把 `'DO 0',` 这一行当成语句边界，报
--   ERROR 1064 ... near ',\n  'DO 0')' —— 实测于 MySQL 8.0.46 官方客户端（NAS 容器内），
--   换行位置与内容有关，很难靠肉眼发现；单行写法没有这个问题。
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
SET @ddl := IF(@grade_exists = 0, 'ALTER TABLE `foray_attendance_rule` ADD COLUMN `grade` varchar(32) NOT NULL DEFAULT ''default'' COMMENT ''档位键：稳定的英文标识，如 default/rookie/manager/long_leave'' AFTER `required_minutes_per_week`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 1.2 applies_to
SET @applies_to_exists := (SELECT COUNT(1)
                           FROM information_schema.COLUMNS
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule'
                             AND COLUMN_NAME = 'applies_to');
SET @ddl := IF(@applies_to_exists = 0, 'ALTER TABLE `foray_attendance_rule` ADD COLUMN `applies_to` varchar(16) NOT NULL DEFAULT ''ALL'' COMMENT ''适用范围：ALL 所有人 / USERS 指定用户 / DEPTS 指定部门'' AFTER `grade`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 1.3 priority
SET @priority_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_rule'
                           AND COLUMN_NAME = 'priority');
SET @ddl := IF(@priority_exists = 0, 'ALTER TABLE `foray_attendance_rule` ADD COLUMN `priority` int NOT NULL DEFAULT 0 COMMENT ''同用户命中多档时优先级，大者优先；同优先级按时长取最大'' AFTER `applies_to`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 2. 新表：档位挂靠（§4.2）
--    applies_to='USERS' 时只认 target_type='USER'；'DEPTS' 时只认 'DEPT'（应用层保证，不加外键）。
--    【唯一键不含 deleted，本表物理删除】建表初版把 deleted 放进了唯一键
--    (tenant_id, rule_id, target_type, target_id, deleted)，以为「软删行不占位」。实际上
--    MyBatis-Plus 的逻辑删除是 UPDATE ... SET deleted = 1，deleted 只有 0/1 两个值：
--    同一个目标「加 → 删 → 加 → 删」到第二次删除时，新行也要变成 deleted = 1，
--    与上一次删除留下的 deleted = 1 旧行撞 uk_rule_target →
--    `Duplicate entry '1-3-USER-100-\x01' for key 'foray_attendance_rule_target.uk_rule_target'`。
--    也就是说「同一个挂靠目标只能被删一次」，改来改去第二次就 500。
--
--    反过来「唯一键去掉 deleted」同样不成立：软删的行还留在表里，照样占着
--    (tenant_id, rule_id, target_type, target_id) 这个位置，删了之后就加不回来。
--
--    结论：本表是纯关联关系（谁适用哪条档位），没有审计价值，软删在这里既不安全也没意义。
--    改为物理删除：(tenant_id, rule_id, target_type, target_id) 唯一天然成立，删掉就能重新加。
--    列定义保留 deleted（NOT NULL DEFAULT b'0'）只为兼容滚动发布期间的旧 jar / 回滚，
--    应用侧不再写入它。存量库的结构修正见下面 2.1 / 2.2。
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
-- 2.1 存量库：uk_rule_target 去掉 deleted
--     判据（只依赖 information_schema 里的一根索引）：
--       * @uk_bad = uk_rule_target 里「不属于 4 列」的列数（典型是 deleted，正常值 0）；
--       * @uk_final_cnt = uk_rule_target 的列数，索引不存在时为 0；
--       * 迁移完成的判据是 @uk_final_cnt = 4 且 @uk_bad = 0；否则整段 2.1.1~2.1.4 全量跑一遍。
--     为什么不按「旧索引 5 列」来判断要不要 DROP：2.1.1 一旦成功、2.1.4 之前任何一步失败，
--     库里留下的就是「索引不存在」，按旧列数判断就会跳过 DROP，最后 2.2 报错而脚本无法自愈。
--     这里让 2.1 在任意半程状态下都能重跑到正确形态（幂等）。
--
--     必须先清掉 deleted = 1 的历史行再建新唯一键：旧逻辑下同一目标可以存在
--     「1 行 deleted=0 + N 行 deleted=1」，新唯一键不放 deleted，这些行会直接撞键。
--     这些行是历史逻辑删除留下的垃圾关联，规则表那边另有自己的软删，丢掉不影响任何结论。
--
--     顺序：删旧索引 → 删 deleted=1 行 → 去重 → 建新索引。
--     反过来的代价：旧索引带 deleted，清完之后新索引一定能建起来，确实没必要先删——
--     但「先 DROP 再清」让 2.1.2 / 2.1.3 不受旧键形态约束，也正好覆盖「索引已经不存在」的半程库。
--     这一段窗口里表没有唯一键，脚本在发布窗口里几秒跑完。
-- -------------------------------------------------------------------------------------
SET @target_tbl_exists := (SELECT COUNT(1)
                           FROM information_schema.TABLES
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule_target');
SET @uk_final_cnt := (SELECT COUNT(1)
                      FROM information_schema.STATISTICS
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'foray_attendance_rule_target'
                        AND INDEX_NAME = 'uk_rule_target');
SET @uk_bad := (SELECT COUNT(1)
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'foray_attendance_rule_target'
                  AND INDEX_NAME = 'uk_rule_target'
                  AND COLUMN_NAME NOT IN ('tenant_id', 'rule_id', 'target_type', 'target_id'));
-- 表不存在（新库首次建表已被上面的 CREATE 带出正确索引）或索引已经是正确的 4 列 → 整段跳过
SET @uk_migrated := (@target_tbl_exists = 0) OR (@uk_final_cnt = 4 AND @uk_bad = 0);

-- 2.1.1 删掉旧唯一索引（若存在）
SET @ddl := IF(@uk_migrated OR @uk_final_cnt = 0, 'DO 0', 'ALTER TABLE `foray_attendance_rule_target` DROP INDEX `uk_rule_target`');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.1.2 物理删除历史上被逻辑删除的挂靠行
--       只在表、列都在时执行；deleted 是 bit(1)，用 b'1' 比较，不做数值隐式转换。
SET @target_deleted_col_exists := (SELECT COUNT(1)
                                   FROM information_schema.COLUMNS
                                   WHERE TABLE_SCHEMA = DATABASE()
                                     AND TABLE_NAME = 'foray_attendance_rule_target'
                                     AND COLUMN_NAME = 'deleted');
SET @ddl := IF(@uk_migrated OR @target_tbl_exists = 0 OR @target_deleted_col_exists = 0, 'DO 0', 'DELETE FROM `foray_attendance_rule_target` WHERE `deleted` = b''1''');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.1.3 去重：同一 (tenant_id, rule_id, target_type, target_id) 只留主键最小的那一行
--       2.1.1 删掉唯一键之后，表在这几秒里是「无键」状态；更重要的是，按 2.1.2 清理之后，
--       正常库里本来就不会再有重复键——但脚本不能靠「本来不会」来保证唯一索引能建起来。
--       自连接写法是 MySQL 官方「删除重复行保留最小 id」的标准做法，兼容 8.0 的 ONLY_FULL_GROUP_BY。
--       只在「进来时唯一键不是正确 4 列」时才需要跑：已经迁移过的库跳过，避免每次重跑都全表自连接。
--       比较用的是 NULL 安全运算符：target_id 是 NOT NULL，但一旦将来有一列放开 NULL，
--       普通 = 会让 NULL 行永远不「重复」，去重悄悄失效。
SET @ddl := IF(@uk_migrated OR @target_tbl_exists = 0, 'DO 0', 'DELETE t1 FROM `foray_attendance_rule_target` t1 INNER JOIN `foray_attendance_rule_target` t2 ON t1.`tenant_id` <=> t2.`tenant_id` AND t1.`rule_id` <=> t2.`rule_id` AND t1.`target_type` <=> t2.`target_type` AND t1.`target_id` <=> t2.`target_id` AND t1.`id` > t2.`id`');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.1.4 建新唯一索引（4 列，不含 deleted）
--       2.1.1 已经把旧索引删掉了，所以这里默认必须 CREATE——重跑时「索引不存在」是常态。
--       只有整段已经迁完（@uk_migrated）才跳过。
SET @ddl := IF(@uk_migrated OR @target_tbl_exists = 0, 'DO 0', 'ALTER TABLE `foray_attendance_rule_target` ADD UNIQUE INDEX `uk_rule_target` (`tenant_id`, `rule_id`, `target_type`, `target_id`) USING BTREE');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 2.2 存量库：确认 uk_rule_target 就是期望的 4 列（防止 2.1 判据以外的历史形态静默漏掉）
--     不满足时直接让脚本报错失败，而不是留下一张「看起来迁移过了」的表。
--     触发失败用「查一张不存在的表」而不是 SIGNAL：MySQL 8.0 禁止 PREPARE 里带 SIGNAL
--     （ERROR 1295 This command is not supported in the prepared statement protocol yet），
--     而本脚本所有分支都要走 PREPARE。报错里出现的表名
--     UK_RULE_TARGET_MUST_BE_4_COLS_WITHOUT_DELETED 就是错误码本身。
--     说明：这条 SQL 能卡住 2.1 之后仍然带 deleted 的唯一键（正常路径不会发生，
--     只有手工改过索引、或 2.1.1 之前就存在另一个同名索引的极端情况才会命中）。
-- -------------------------------------------------------------------------------------
SET @uk_bad := (SELECT COUNT(1)
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'foray_attendance_rule_target'
                  AND INDEX_NAME = 'uk_rule_target'
                  AND COLUMN_NAME NOT IN ('tenant_id', 'rule_id', 'target_type', 'target_id'));
SET @uk_final_cnt := (SELECT COUNT(1)
                      FROM information_schema.STATISTICS
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'foray_attendance_rule_target'
                        AND INDEX_NAME = 'uk_rule_target');
SET @ddl := IF(@uk_final_cnt <> 4 OR @uk_bad > 0, 'SELECT 1 FROM `UK_RULE_TARGET_MUST_BE_4_COLS_WITHOUT_DELETED` LIMIT 1', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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
SET @ddl := IF(@base_req_exists = 0, 'ALTER TABLE `foray_attendance_weekly_summary` ADD COLUMN `base_required_minutes_per_week` int DEFAULT NULL COMMENT ''档位原值（未按请假折算）；NULL 表示历史行，读侧回落 required_minutes_per_week。注意：required_minutes_per_week 是本周实际适用的阈值（已按请假折算），本列只是它的折算前原值，两者不是重复字段'' AFTER `required_minutes_per_week`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- -------------------------------------------------------------------------------------
-- 3.3 foray_attendance_weekly_summary 加 matched_by / grade / caliber
--    三列都是「结算当时的结论」，不是可以现查出来的信息：
--      matched_by = 命中依据 ALL / USER:12 / DEPT:103 / GLOBAL / FALLBACK（P0-1）
--      grade      = 结算当时的档位键，如 default / rookie（P1-3）
--      caliber    = 达标判定口径 gte（大于等于）/ gt（严格大于，已废弃）（P1-2）
--    为什么必须落库而不是反查规则：挂靠关系会被调整、规则会被改名，反查只能回答
--    「这条规则现在适用于谁 / 现在叫什么档」，答不了「那周为什么命中这档」，
--    还会让历史显示跟着改配置变化，违反 spec §2「结论不可追溯篡改」。
--
--    三列都不进幂等指纹（ForayAttendanceWeeklySummaryMapper#selectByFingerprint 仍只比
--    rule_id / base_required_minutes_per_week / required_minutes_per_week / punch_fingerprint）：
--    它们只影响可解释性，进了指纹会让「改一次挂靠」给全公司凭空多出一版快照。
--
--    caliber 的历史打标（3.3.2）：加列前就已存在、且口径未记录的行一律标 'gt'。
--    判据是「这行是什么时候结出来的」而不是「现在是什么口径」——本次上线前的结算都按
--    `>`（严格大于）判定，不回填历史结论，所以只标口径、不动 met_required。
--    切分方式用「加列这一刻的最大 id」而不是 create_time：id 是自增的，max(id) 一定是
--    迁移前写入的最后一行，不受时区/手工改 create_time 影响。这段本身也幂等——
--    第一次跑之后就没有 caliber IS NULL 且 id <= @cut 的行了。
--
--    三个 ALTER 拆开写而不是合成一条：中途失败时已完成的部分在下一次重跑时会被
--    information_schema 判断跳过，不会出现「一条 ALTER 里第二列已存在 → 整条失败」。
-- -------------------------------------------------------------------------------------
SET @matched_by_exists := (SELECT COUNT(1)
                           FROM information_schema.COLUMNS
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_weekly_summary'
                             AND COLUMN_NAME = 'matched_by');
SET @ddl := IF(@matched_by_exists = 0, 'ALTER TABLE `foray_attendance_weekly_summary` ADD COLUMN `matched_by` varchar(32) DEFAULT NULL COMMENT ''命中依据：ALL / USER:12 / DEPT:103 / GLOBAL / FALLBACK，结算当时写死；NULL 表示加列前的历史行（未记录）'' AFTER `rule_id`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @grade_col_exists := (SELECT COUNT(1)
                          FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'foray_attendance_weekly_summary'
                            AND COLUMN_NAME = 'grade');
SET @ddl := IF(@grade_col_exists = 0, 'ALTER TABLE `foray_attendance_weekly_summary` ADD COLUMN `grade` varchar(32) DEFAULT NULL COMMENT ''结算当时的档位键（规则改名不影响历史）；NULL 表示加列前的历史行，读侧如实返回 null 而不是 default'' AFTER `matched_by`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @caliber_exists := (SELECT COUNT(1)
                        FROM information_schema.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'foray_attendance_weekly_summary'
                          AND COLUMN_NAME = 'caliber');
SET @ddl := IF(@caliber_exists = 0, 'ALTER TABLE `foray_attendance_weekly_summary` ADD COLUMN `caliber` varchar(16) DEFAULT NULL COMMENT ''达标判定口径：gte=大于等于（当前）/ gt=严格大于（已废弃）；NULL 表示未记录'' AFTER `grade`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3.3.2 历史行打标：加列之前就存在的行按旧口径 `>` 结出来
SET @caliber_cut := (SELECT IFNULL(MAX(`id`), 0) FROM `foray_attendance_weekly_summary`);
UPDATE `foray_attendance_weekly_summary`
SET `caliber` = 'gt'
WHERE `caliber` IS NULL
  AND `id` <= @caliber_cut;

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

--    第二段也包进 PREPARE 执行：`mysql -e "<整份脚本>"` 与 `mysql < 脚本` 两种喂法
--    都依赖客户端自己切分语句，裸 UPDATE 与前后 `SET @ddl := IF(...)` 混在一起时
--    容易被按错的分号切开（文件头记录过 `'DO 0',` 处切错的实测）；形状与其余段落一致最稳。
SET @ddl := 'UPDATE `foray_attendance_rule` SET `remark` = REPLACE(`remark`, ''严格大于'', ''不少于'') WHERE `remark` LIKE ''%严格大于%''';
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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
--   * 「回滚结构」与「撤销 2.1 的索引修正」是两件事：DOWN 只把唯一键恢复成建表初版
--     （含 deleted）再删表，整体做完表就没了；万一因为某种原因表被保留下来（例如 2.1 之前
--     手动改过结构、DOWN 只跑了这一段），uk_rule_target 必须先恢复成含 deleted 的形态，
--     否则旧 jar 的逻辑删除在「删掉再挂同一个」时会撞键——这也是初始反模式。
-- =====================================================================================

-- DOWN ---------------------------------------------- 1. 删示例档位（一并清掉其挂靠）
--   挂靠表可能已经被上一轮回滚删掉，所以对它的 DELETE 也走存在性分支：
--   回滚段本身也要可重复执行（回滚两次不能报 ERROR 1146）。
SET @target_tbl_exists := (SELECT COUNT(1)
                           FROM information_schema.TABLES
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_rule_target');
SET @ddl := IF(@target_tbl_exists > 0, 'DELETE FROM `foray_attendance_rule_target` WHERE `rule_id` IN (2, 3, 4)', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DELETE FROM `foray_attendance_rule` WHERE `id` IN (2, 3, 4);

-- DOWN ---------------------------------------------- 2. 恢复 uk_rule_target 为建表初版（含 deleted）
--   幂等：索引已经是 5 列（带 deleted）或表不存在时什么都不做。
SET @down_uk_cnt := (SELECT COUNT(1)
                     FROM information_schema.STATISTICS
                     WHERE TABLE_SCHEMA = DATABASE()
                       AND TABLE_NAME = 'foray_attendance_rule_target'
                       AND INDEX_NAME = 'uk_rule_target');
SET @down_uk_has_deleted := (SELECT COUNT(1)
                             FROM information_schema.STATISTICS
                             WHERE TABLE_SCHEMA = DATABASE()
                               AND TABLE_NAME = 'foray_attendance_rule_target'
                               AND INDEX_NAME = 'uk_rule_target'
                               AND COLUMN_NAME = 'deleted');
SET @down_need_restore := (@down_uk_cnt > 0 AND @down_uk_cnt <> 5) OR (@down_uk_cnt > 0 AND @down_uk_has_deleted = 0);

SET @ddl := IF(@down_need_restore, 'ALTER TABLE `foray_attendance_rule_target` DROP INDEX `uk_rule_target`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl := IF(@down_need_restore, 'ALTER TABLE `foray_attendance_rule_target` ADD UNIQUE INDEX `uk_rule_target` (`tenant_id`, `rule_id`, `target_type`, `target_id`, `deleted`) USING BTREE', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- DOWN ---------------------------------------------- 3. 删挂靠表
DROP TABLE IF EXISTS `foray_attendance_rule_target`;

-- DOWN ---------------------------------------------- 4. 规则表去掉三列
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

-- DOWN ---------------------------------------------- 5. 快照表去掉折算原值列
SET @base_req_exists := (SELECT COUNT(1)
                         FROM information_schema.COLUMNS
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME = 'foray_attendance_weekly_summary'
                           AND COLUMN_NAME = 'base_required_minutes_per_week');
SET @ddl := IF(@base_req_exists > 0, 'ALTER TABLE `foray_attendance_weekly_summary` DROP COLUMN `base_required_minutes_per_week`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- DOWN ---------------------------------------------- 6. 快照表去掉 matched_by / grade / caliber（对应 UP 3.3）
--   顺序与 UP 相反，逐列判断存在性，可重复执行。
--     matched_by 反过来不加（删掉就是丢解释），grade / caliber 同理：回滚只撤结构，
--     历史快照里的 met_required 结论不会被改写。
SET @caliber_exists := (SELECT COUNT(1)
                        FROM information_schema.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'foray_attendance_weekly_summary'
                          AND COLUMN_NAME = 'caliber');
SET @ddl := IF(@caliber_exists > 0, 'ALTER TABLE `foray_attendance_weekly_summary` DROP COLUMN `caliber`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @grade_col_exists := (SELECT COUNT(1)
                          FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'foray_attendance_weekly_summary'
                            AND COLUMN_NAME = 'grade');
SET @ddl := IF(@grade_col_exists > 0, 'ALTER TABLE `foray_attendance_weekly_summary` DROP COLUMN `grade`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @matched_by_exists := (SELECT COUNT(1)
                           FROM information_schema.COLUMNS
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'foray_attendance_weekly_summary'
                             AND COLUMN_NAME = 'matched_by');
SET @ddl := IF(@matched_by_exists > 0, 'ALTER TABLE `foray_attendance_weekly_summary` DROP COLUMN `matched_by`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- DOWN 结束