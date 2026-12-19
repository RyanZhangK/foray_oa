SET NAMES utf8mb4;

-- ============================================================================
-- OA-15 回滚（DOWN）
--
-- 先停写再执行：审计表改名为 foray_member_audit_archive 保留全部数据，不删历史；
-- 再次执行 UP 会新建空的 foray_member_audit，归档表不被覆盖。
-- 权限种子回滚只移除 2407 菜单与对应角色授权行，不动业务数据。
-- 可重复执行。
-- ============================================================================

SET @audit_exists := (SELECT COUNT(*)
                      FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'foray_member_audit');
SET @archive_exists := (SELECT COUNT(*)
                        FROM information_schema.TABLES
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = 'foray_member_audit_archive');
SET @ddl := IF(@audit_exists = 1 AND @archive_exists = 0,
               'RENAME TABLE `foray_member_audit` TO `foray_member_audit_archive`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DELETE FROM `system_role_menu` WHERE `menu_id` = 2407;
DELETE FROM `system_menu` WHERE `id` = 2407;
