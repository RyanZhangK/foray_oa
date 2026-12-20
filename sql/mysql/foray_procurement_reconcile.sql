-- 字符集：必须显式 SET NAMES utf8mb4，避免中文注释被二次编码写成乱码。
SET NAMES utf8mb4;
USE foray_oa;

-- =====================================================================================
-- Foray OA · procurement 模块 · OA-06 采购审批对账 / OA-07 维护角色默认权限收口 增量迁移
--
-- 本次变更（只做增量，不改历史 CREATE TABLE 定义）：
--   1) 新表 foray_procurement_reconcile_audit：记录对账修复（repaired）的审计；
--      唯一键 uk_reconcile_audit_repair 保证同一修复重复执行不新增审计。
--   2) 新增权限码 foray:procurement:reconcile（菜单 id=25710，挂在采购申请 25701 下），
--      仅作为维护/运维能力声明，不绑定任何真实角色（不写 system_role_menu）。
--   3) 采购维护员（角色 id=25700）默认收回 submit / cancel / purchase / close
--      （维护不含审批，也不默认业务写）；需要时由管理员在「角色管理」显式授权。
--
-- 可重复执行：CREATE TABLE IF NOT EXISTS + INSERT ... WHERE NOT EXISTS + DELETE。
-- 执行方式：只执行 UP 段（截断 `-- DOWN` 之后的内容），并在同一连接内按顺序执行。
--   awk '/^-- DOWN/{exit} {print}' sql/mysql/foray_procurement_reconcile.sql \
--     | mysql -h<host> -P<port> -u<user> -p foray_oa
-- 或在客户端中只选中 UP 段执行；本文件不含会话级 PREPARE，单连接即可（SET NAMES/USE 与后续语句同连接）。
-- 切勿整文件 `mysql < 本文件`：会把 UP 之后紧接的 DOWN 一起执行，最终停在回滚态。
-- =====================================================================================

-- ----------------------------
-- UP（迁移）
-- ----------------------------
CREATE TABLE IF NOT EXISTS `foray_procurement_reconcile_audit`
(
    `id`                      bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `application_id`          bigint       NOT NULL COMMENT '采购申请编号',
    `application_no`          varchar(64)  NOT NULL DEFAULT '' COMMENT '采购编号（冗余，便于排查）',
    `from_status`             tinyint      NOT NULL COMMENT '修复前本地业务状态',
    `to_status`               tinyint      NOT NULL COMMENT '修复后业务状态',
    `process_instance_id`     varchar(64)  NOT NULL DEFAULT '' COMMENT '修复前本地流程实例编号（可能为占位值 SUBMITTING）',
    `bpm_process_instance_id` varchar(64)           DEFAULT NULL COMMENT 'BPM 流程实例编号',
    `bpm_status`              int                   DEFAULT NULL COMMENT 'BPM 流程实例状态',
    `result`                  varchar(32)  NOT NULL DEFAULT 'REPAIRED' COMMENT '结果编码',
    `message`                 varchar(500)          DEFAULT NULL COMMENT '说明',
    `creator`                 varchar(64)           DEFAULT '' COMMENT '创建者',
    `create_time`             datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                 varchar(64)           DEFAULT '' COMMENT '更新者',
    `update_time`             datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                 tinyint      NOT NULL DEFAULT 0 COMMENT '是否删除（逻辑删除，0 否 1 是）',
    `tenant_id`               bigint       NOT NULL DEFAULT 1 COMMENT '租户编号（单组织固定 1）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_reconcile_audit_repair` (`application_id`, `from_status`, `to_status`, `process_instance_id`, `deleted`),
    KEY `idx_reconcile_audit_application` (`application_id`),
    KEY `idx_reconcile_audit_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='采购对账修复审计（同一 repair 重复执行不新增）';

-- 权限码：采购审批对账（维护/运维专用；不绑真实角色）
INSERT INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`, `component`,
                           `component_name`, `status`, `visible`, `keep_alive`, `always_show`, `creator`,
                           `create_time`, `updater`, `update_time`, `deleted`)
SELECT 25710, '采购审批对账', 'foray:procurement:reconcile', 3, 9, 25701, '', '', '', NULL, 0, b'1', b'1', b'1',
       'admin', NOW(), 'admin', NOW(), b'0'
WHERE NOT EXISTS(SELECT 1 FROM `system_menu` WHERE `id` = 25710);

-- 维护员默认不含业务写（提交 / 撤销 / 采购完成 / 关闭）；审批动作本来就不在本模块权限码内。
DELETE
FROM `system_role_menu`
WHERE `role_id` = 25700
  AND `menu_id` IN (25706, 25707, 25708, 25709)
  AND `tenant_id` = 1;

-- ----------------------------
-- DOWN（回滚，可重复执行）
-- ----------------------------
-- 说明：回滚只撤销本次新增的菜单权限与审计表；维护员的四个业务写菜单按迁移前的种子状态恢复。
--       回滚段可重复执行（DELETE / DROP IF EXISTS / WHERE NOT EXISTS）。
--       注意：本文件不能整文件执行，须只执行 UP 段（见 README §6 与仓库根 README 的 sed 用法）。
DELETE FROM `system_menu` WHERE `id` = 25710 AND `permission` = 'foray:procurement:reconcile';
DROP TABLE IF EXISTS `foray_procurement_reconcile_audit`;
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25700, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1
FROM `system_menu` m
WHERE m.`id` IN (25706, 25707, 25708, 25709)
  AND NOT EXISTS(SELECT 1 FROM `system_role_menu` rm
                 WHERE rm.`role_id` = 25700 AND rm.`menu_id` = m.`id` AND rm.`tenant_id` = 1);
