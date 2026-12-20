SET NAMES utf8mb4;

-- ============================================================================
-- OA-15 组织成员与在途任务明确交接（UP）
--
-- 只做增量：新增审计表 + 组织成员管理权限种子，不改 system_users / system_dept 结构。
-- 历史用户与部门行原样保留；离队只停用账号，不删除行。
-- 重复执行安全：CREATE TABLE IF NOT EXISTS / INSERT IGNORE / NOT EXISTS。
-- ============================================================================

CREATE TABLE IF NOT EXISTS `foray_member_audit`
(
    `id`                  bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`           bigint       NOT NULL DEFAULT 1 COMMENT '租户编号',
    `user_id`             bigint       NOT NULL COMMENT '成员用户编号',
    `action`              varchar(16)  NOT NULL COMMENT '动作：JOIN 入队 / TRANSFER 转组 / LEAVE 离队 / HANDOVER 明确交接',
    `operator_id`         bigint       NOT NULL COMMENT '操作人用户编号',
    `reason`              varchar(255) NULL DEFAULT NULL COMMENT '操作原因',
    `before_value`        varchar(255) NULL DEFAULT NULL COMMENT '变更前快照（JSON）',
    `after_value`         varchar(255) NULL DEFAULT NULL COMMENT '变更后快照（JSON）',
    `task_id`             varchar(64)  NULL DEFAULT NULL COMMENT '交接任务编号（仅 HANDOVER）',
    `process_instance_id` varchar(64)  NULL DEFAULT NULL COMMENT '流程实例编号（仅 HANDOVER）',
    `create_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_member_audit_user` (`tenant_id`, `user_id`) USING BTREE,
    INDEX `idx_member_audit_time` (`tenant_id`, `create_time`) USING BTREE
) ENGINE = InnoDB
  AUTO_INCREMENT = 1
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '组织成员变更审计（OA-15）';

-- 权限码：与 OrgMemberController 上 @PreAuthorize 的字符串逐字一致。
-- 菜单 id 2407：紧接日程菜单 2400–2406；type=3 按钮，挂在根下即可被权限缓存收录。
INSERT IGNORE INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                                  `component`, `component_name`, `status`, `visible`, `keep_alive`,
                                  `always_show`, `creator`, `updater`, `deleted`)
VALUES (2407, '组织成员管理', 'system:member:manage', 3, 10, 0, '', '', NULL, NULL, 0, b'1', b'1', b'1',
        'system', 'system', b'0');

-- 只授予租户管理员角色；其它角色由管理员在「角色管理」里显式授权（角色另验授权）。
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `updater`, `deleted`, `tenant_id`)
SELECT r.id, 2407, 'system', 'system', b'0', r.tenant_id
FROM `system_role` r
WHERE r.code = 'tenant_admin'
  AND r.deleted = b'0'
  AND NOT EXISTS (SELECT 1 FROM `system_role_menu` rm
                  WHERE rm.role_id = r.id AND rm.menu_id = 2407 AND rm.deleted = b'0');
