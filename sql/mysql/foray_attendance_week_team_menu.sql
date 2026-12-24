-- 字符集：必须显式 SET NAMES utf8mb4（中文菜单名/文案）。
SET NAMES utf8mb4;

-- =====================================================================================
-- Foray OA · attendance 模块 · 全队周结算查看权限（3043）增量迁移
--
-- 背景：foray:attendance:week:team:query（菜单 3043）只出现在 foray_attendance.sql 的
--   全量建表种子里；41f80f6 之后新建的库由 init 脚本获得，但此前已初始化的旧库不会
--   因为重跑全量脚本而补到该行（CREATE/INSERT IGNORE 只解决已有行的重复，不会补历史缺行）。
--
-- 本次变更：仅补 system_menu 3043 的权限定义（只读权限码），不授予任何角色。
--   * 不写 system_role_menu：授权必须由管理员通过管理端显式配置，避免权限扩大。
--   * 与 25710（foray:procurement:reconcile，采购审批对账）不是同一语义，不合并、不改动它。
--   * 新库的基础建表 docker/mysql/init/foray_attendance.sql 已包含 3043 最终态。
--
-- 可重复执行：INSERT IGNORE；已存在同 id 行时保持原样。
-- 回滚：文件末尾 -- DOWN 段只删 3043 菜单及其角色关联行，可重复执行。
-- =====================================================================================

-- =====================================================================================
-- UP（迁移）
-- =====================================================================================
INSERT IGNORE INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                                  `component`, `component_name`, `status`, `visible`, `keep_alive`,
                                  `always_show`, `creator`, `updater`, `deleted`)
VALUES (3043, '全队周结算查看/成员考勤查看', 'foray:attendance:week:team:query', 3, 4, 3004, '', '', NULL, NULL,
        0, b'1', b'1', b'1', 'system', 'system', b'0');

-- =====================================================================================
-- DOWN（回滚）
-- =====================================================================================
-- 先删角色关联再删菜单；3043 无其他来源，关联行只可能来自人工配置，随菜单一并移除。
DELETE FROM `system_role_menu` WHERE `menu_id` = 3043;
DELETE FROM `system_menu` WHERE `id` = 3043 AND `permission` = 'foray:attendance:week:team:query';
