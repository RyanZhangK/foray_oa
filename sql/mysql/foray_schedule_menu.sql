-- 字符集：必须显式 SET NAMES utf8mb4。
-- 少了这一行，`mysql < 本文件` 会按服务器/客户端默认字符集解读 UTF-8 字节，
-- 中文会被二次编码成「æ—¥ç¨‹」这类乱码写进库，且事后无论怎么读都是坏的。
SET NAMES utf8mb4;

-- ============================================================================
-- Foray OA · 日程（schedule）模块的菜单与权限种子（补偿脚本）
--
-- 背景：foray_schedule.sql 只建业务表，未随附 system_menu / 角色授权种子，
--       导致接口上线后没有任何权限码可授予。本脚本补齐这一缺口，可独立执行。
--
-- 幂等策略：
--   · system_menu 主键 id 固定，INSERT IGNORE 天然幂等；
--   · system_role 主键 id 固定，INSERT IGNORE 天然幂等；
--   · system_role_menu 只有自增 id、无 (role_id, menu_id) 唯一键，
--     因此先用 NOT EXISTS 去重再插入，重复执行不会产生重复授权行。
--
-- 字段口径（已对照 sql/mysql/ruoyi-vue-pro.sql 核实）：
--   · system_menu 无 tenant_id 列；
--   · system_role.type 取 RoleTypeEnum：1 内置 / 2 自定义；
--   · system_role.data_scope 取 DataScopeEnum：1 全部 / 2 指定部门 / 3 本部门 / 4 本部门及以下 / 5 仅本人；
--   · system_role.status=0 正常。
--
-- 菜单 id 段：2400–2499（考勤占 3000–3099、采购占 25700–25799，互不冲突）。
-- 权限码：与 Controller 上 @PreAuthorize 的字符串逐字一致：
--         foray:schedule:create / query / update / delete
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1. 菜单与按钮权限（type：1 目录 / 2 菜单 / 3 按钮）
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                                  `component`, `component_name`, `status`, `visible`, `keep_alive`,
                                  `always_show`, `creator`, `updater`, `deleted`)
VALUES (2400, '日程管理', '', 1, 50, 0, 'foray-schedule', 'ep:calendar', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (2401, '我的日程', '', 2, 1, 2400, 'my', 'ep:clock', 'foray/schedule/my/index', 'ForayScheduleMy', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (2402, '日程列表', 'foray:schedule:query', 2, 2, 2400, 'list', 'ep:list', 'foray/schedule/list/index', 'ForayScheduleList', 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       -- 按钮：挂在「我的日程」下
       (2403, '日程查询', 'foray:schedule:query', 3, 1, 2401, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (2404, '日程新增', 'foray:schedule:create', 3, 2, 2401, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (2405, '日程修改', 'foray:schedule:update', 3, 3, 2401, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0'),
       (2406, '日程删除', 'foray:schedule:delete', 3, 4, 2401, '', '', NULL, NULL, 0, b'1', b'1', b'1', 'system', 'system', b'0');

-- ---------------------------------------------------------------------------
-- 2. 角色：日程维护员
--    data_scope=3（本部门）：维护员看不到其它部门的日程，避免越权面。
--    如需全量，由管理员在「角色管理」里改，不在种子里预置。
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`,
                                   `status`, `type`, `remark`, `creator`, `updater`, `deleted`, `tenant_id`)
VALUES (2400, '日程维护员', 'foray_schedule', 50, 3, '', 0, 2, 'Foray OA 日程模块维护员',
        'system', 'system', b'0', 1);

-- ---------------------------------------------------------------------------
-- 3. 角色与菜单授权（先 NOT EXISTS 去重，再插入）
--    只授 2400 目录、2401 我的日程、2403–2406 四个按钮；
--    2402「日程列表」不授给维护员，留给部门负责人/管理员。
-- ---------------------------------------------------------------------------
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `updater`, `deleted`, `tenant_id`)
SELECT t.role_id, t.menu_id, t.creator, t.updater, t.deleted, t.tenant_id
FROM (SELECT 2400 AS role_id, 2400 AS menu_id, 'system' AS creator, 'system' AS updater, b'0' AS deleted, 1 AS tenant_id
      UNION ALL SELECT 2400, 2401, 'system', 'system', b'0', 1
      UNION ALL SELECT 2400, 2403, 'system', 'system', b'0', 1
      UNION ALL SELECT 2400, 2404, 'system', 'system', b'0', 1
      UNION ALL SELECT 2400, 2405, 'system', 'system', b'0', 1
      UNION ALL SELECT 2400, 2406, 'system', 'system', b'0', 1) t
WHERE NOT EXISTS (SELECT 1 FROM `system_role_menu` rm
                  WHERE rm.role_id = t.role_id AND rm.menu_id = t.menu_id AND rm.deleted = b'0');

-- ============================================================================
-- 执行顺序建议：
--   1) 基座库（yudao 官方 sql）→ 2) foray_schedule.sql → 3) 本脚本
-- 校验命令（执行后应各返回 1 行）：
--   SELECT id, permission FROM system_menu WHERE id BETWEEN 2400 AND 2406;
--   SELECT id, code, data_scope, status FROM system_role WHERE code = 'foray_schedule';
--   SELECT COUNT(*) FROM system_role_menu WHERE role_id = 2400 AND deleted = b'0';  -- 应为 6
-- ============================================================================