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
-- 冲突与幂等（显式失败，不做静默覆盖/重复插入）：
--   * id=3043 已存在且 permission 相同（无论名称/创建人）：跳过，保留原行；
--   * id=3043 已存在但 permission 不同、或已软删除：SIGNAL 45000 中止，要求人工核对；
--   * 其它 id 已占用同一 permission：SIGNAL 45000 中止，避免生成重复权限码。
--
-- 归属标记：仅本迁移 INSERT 的行把 creator/updater 写成
--   'foray_attendance_week_team_menu_migration'。DOWN 只在该标记行仍存在时删除它
--   及其 system_role_menu 关联；预存菜单（含 init 的 creator='system'）和全部授权无损。
--   重复执行 UP 不会重复插入；重复执行 DOWN 在标记行已删后为空操作。
--
-- 文件末尾 -- DOWN 段不能整文件执行（与 rule_grades 一样），见 sql/mysql/README.md。
-- =====================================================================================

-- =====================================================================================
-- UP（迁移）
-- =====================================================================================
DROP PROCEDURE IF EXISTS `foray_attendance_week_team_menu_up`;
DELIMITER $$
CREATE PROCEDURE `foray_attendance_week_team_menu_up`()
BEGIN
  DECLARE v_id_rows INT DEFAULT 0;
  DECLARE v_exact_active INT DEFAULT 0;
  DECLARE v_same_permission_other INT DEFAULT 0;

  SELECT COUNT(*) INTO v_id_rows
    FROM `system_menu` WHERE `id` = 3043;
  SELECT COUNT(*) INTO v_exact_active
    FROM `system_menu`
   WHERE `id` = 3043 AND `deleted` = b'0'
     AND `permission` = 'foray:attendance:week:team:query';
  SELECT COUNT(*) INTO v_same_permission_other
    FROM `system_menu`
   WHERE `id` <> 3043 AND `deleted` = b'0'
     AND `permission` = 'foray:attendance:week:team:query';

  IF v_id_rows > 0 AND v_exact_active = 0 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'week_team_menu: menu 3043 exists but not as active foray:attendance:week:team:query; refusing to overwrite, reconcile manually.';
  END IF;

  IF v_same_permission_other > 0 THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'week_team_menu: foray:attendance:week:team:query already exists under another active menu; refusing duplicate.';
  END IF;

  IF v_exact_active = 0 THEN
    INSERT INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                               `component`, `component_name`, `status`, `visible`, `keep_alive`,
                               `always_show`, `creator`, `updater`, `deleted`)
    VALUES (3043, '全队周结算查看/成员考勤查看', 'foray:attendance:week:team:query', 3, 4, 3004, '', '', NULL, NULL,
            0, b'1', b'1', b'1', 'foray_attendance_week_team_menu_migration',
            'foray_attendance_week_team_menu_migration', b'0');
  END IF;
END$$
DELIMITER ;
CALL `foray_attendance_week_team_menu_up`();
DROP PROCEDURE IF EXISTS `foray_attendance_week_team_menu_up`;

-- =====================================================================================
-- DOWN（回滚）
-- =====================================================================================
DROP PROCEDURE IF EXISTS `foray_attendance_week_team_menu_down`;
DELIMITER $$
CREATE PROCEDURE `foray_attendance_week_team_menu_down`()
BEGIN
  DECLARE v_owned INT DEFAULT 0;

  SELECT COUNT(*) INTO v_owned
    FROM `system_menu`
   WHERE `id` = 3043 AND `permission` = 'foray:attendance:week:team:query'
     AND `creator` = 'foray_attendance_week_team_menu_migration';

  IF v_owned > 0 THEN
    -- 先删角色关联再删菜单：仅当 3043 是本迁移创建的标记行时才清理其关联。
    DELETE FROM `system_role_menu` WHERE `menu_id` = 3043;
    DELETE FROM `system_menu`
     WHERE `id` = 3043 AND `permission` = 'foray:attendance:week:team:query'
       AND `creator` = 'foray_attendance_week_team_menu_migration';
  END IF;
END$$
DELIMITER ;
CALL `foray_attendance_week_team_menu_down`();
DROP PROCEDURE IF EXISTS `foray_attendance_week_team_menu_down`;
