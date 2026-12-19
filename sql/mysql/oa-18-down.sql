SET NAMES utf8mb4;

-- ============================================================================
-- OA-18 回滚（DOWN）
--
-- 先停写再执行：事件箱改名为 foray_notify_event_archive 保留全部事件/失败/重放痕迹，
-- 再次 UP 会新建空的 foray_notify_event，归档表不被覆盖。
-- system_notify_message 只撤销本次新增的索引与列，历史站内信正文、已读状态、
-- 模板字段原样保留；重放 UP 后历史行新增列为 NULL（不伪造分类与深链）。
-- 权限种子回滚只移除 2408 菜单与对应角色授权行。可重复执行。
-- ============================================================================

SET @idx_exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND INDEX_NAME = 'uk_notify_msg_event');
SET @ddl := IF(@idx_exists > 0, 'ALTER TABLE `system_notify_message` DROP INDEX `uk_notify_msg_event`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND INDEX_NAME = 'idx_notify_msg_category');
SET @ddl := IF(@idx_exists > 0, 'ALTER TABLE `system_notify_message` DROP INDEX `idx_notify_msg_category`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'event_key');
SET @ddl := IF(@col_exists > 0, 'ALTER TABLE `system_notify_message` DROP COLUMN `event_key`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'business_id');
SET @ddl := IF(@col_exists > 0, 'ALTER TABLE `system_notify_message` DROP COLUMN `business_id`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'business_type');
SET @ddl := IF(@col_exists > 0, 'ALTER TABLE `system_notify_message` DROP COLUMN `business_type`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'category');
SET @ddl := IF(@col_exists > 0, 'ALTER TABLE `system_notify_message` DROP COLUMN `category`', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @event_exists := (SELECT COUNT(*) FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'foray_notify_event');
SET @archive_exists := (SELECT COUNT(*) FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'foray_notify_event_archive');
SET @ddl := IF(@event_exists = 1 AND @archive_exists = 0,
               'RENAME TABLE `foray_notify_event` TO `foray_notify_event_archive`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DELETE FROM `system_role_menu` WHERE `menu_id` = 2408;
DELETE FROM `system_menu` WHERE `id` = 2408;
