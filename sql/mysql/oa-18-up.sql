SET NAMES utf8mb4;

-- ============================================================================
-- OA-18 消息分类、业务深链与事件可靠投递（UP）
--
-- 只做增量：system_notify_message 增加分类/深链/事件键列，新增 foray_notify_event 事件箱；
-- 历史站内信保持原样，category/business_type/business_id/event_key 均为 NULL，
-- 不补写、不伪造历史已读或确认。重复执行安全（逐列/逐索引检查 information_schema）。
-- ============================================================================

-- 1. system_notify_message 扩展列（历史行 NULL）
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'category');
SET @ddl := IF(@col_exists = 0,
               'ALTER TABLE `system_notify_message` ADD COLUMN `category` varchar(16) NULL DEFAULT NULL COMMENT ''消息分类：NOTICE/TODO/REMINDER，历史消息为 NULL'' AFTER `template_params`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'business_type');
SET @ddl := IF(@col_exists = 0,
               'ALTER TABLE `system_notify_message` ADD COLUMN `business_type` varchar(32) NULL DEFAULT NULL COMMENT ''深链业务类型白名单：NOTICE/REQUEST/PROCESS_INSTANCE'' AFTER `category`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'business_id');
SET @ddl := IF(@col_exists = 0,
               'ALTER TABLE `system_notify_message` ADD COLUMN `business_id` varchar(64) NULL DEFAULT NULL COMMENT ''深链业务编号'' AFTER `business_type`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND COLUMN_NAME = 'event_key');
SET @ddl := IF(@col_exists = 0,
               'ALTER TABLE `system_notify_message` ADD COLUMN `event_key` varchar(128) NULL DEFAULT NULL COMMENT ''事件幂等键：同一租户+事件键+收件人只投递一条'' AFTER `business_id`',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. 事件键+收件人唯一索引：同一公告/待办事件给多个收件人各投一条；历史行 event_key 为 NULL 不参与唯一冲突
SET @idx_exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND INDEX_NAME = 'uk_notify_msg_event');
SET @ddl := IF(@idx_exists = 0,
               'ALTER TABLE `system_notify_message` ADD UNIQUE INDEX `uk_notify_msg_event` (`tenant_id`, `event_key`, `user_id`)',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. 本人分页按分类筛选的辅助索引
SET @idx_exists := (SELECT COUNT(*) FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'system_notify_message'
                      AND INDEX_NAME = 'idx_notify_msg_category');
SET @ddl := IF(@idx_exists = 0,
               'ALTER TABLE `system_notify_message` ADD INDEX `idx_notify_msg_category` (`tenant_id`, `user_id`, `user_type`, `category`, `read_status`)',
               'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4. 通知事件箱：业务事务内落事件，提交后按条件抢占投递，失败退避可重放
CREATE TABLE IF NOT EXISTS `foray_notify_event`
(
    `id`            bigint       NOT NULL AUTO_INCREMENT COMMENT '事件编号',
    `tenant_id`     bigint       NOT NULL DEFAULT 1 COMMENT '租户编号',
    `event_key`     varchar(128) NOT NULL COMMENT '事件幂等键（同一租户+事件键+收件人唯一）',
    `user_id`       bigint       NOT NULL COMMENT '收件人编号',
    `user_type`     tinyint      NOT NULL DEFAULT 2 COMMENT '收件人类型：2 管理员/成员账号',
    `category`      varchar(16)  NOT NULL COMMENT '消息分类：NOTICE/TODO/REMINDER',
    `business_type` varchar(32)  NULL DEFAULT NULL COMMENT '深链业务类型',
    `business_id`   varchar(64)  NULL DEFAULT NULL COMMENT '深链业务编号',
    `content`       varchar(1024) NOT NULL COMMENT '消息内容',
    `status`        varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT '投递状态：PENDING/PROCESSING/SENT/FAILED/DEAD',
    `attempts`      int          NOT NULL DEFAULT 0 COMMENT '已尝试投递次数',
    `next_retry_at` datetime     NULL DEFAULT NULL COMMENT '下次可投递时间（空=立即）',
    `last_error`    varchar(512) NULL DEFAULT NULL COMMENT '最近失败原因',
    `sent_time`     datetime     NULL DEFAULT NULL COMMENT '成功投递时间',
    `creator`       varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_notify_event` (`tenant_id`, `event_key`, `user_id`) USING BTREE,
    INDEX `idx_notify_event_due` (`tenant_id`, `status`, `next_retry_at`) USING BTREE
) ENGINE = InnoDB
  AUTO_INCREMENT = 1
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '通知事件箱（OA-18）';

-- 5. 重放事件权限：与 NotifyMessageController#replayEvents 的 @PreAuthorize 字符串一致
-- 菜单 id 2408：紧接 OA-15 菜单 2407；type=3 按钮，仅自动授予租户管理员。
INSERT IGNORE INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`,
                                  `component`, `component_name`, `status`, `visible`, `keep_alive`,
                                  `always_show`, `creator`, `updater`, `deleted`)
VALUES (2408, '通知事件重放', 'system:notify-message:update', 3, 10, 0, '', '', NULL, NULL, 0, b'1', b'1', b'1',
        'system', 'system', b'0');

INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `updater`, `deleted`, `tenant_id`)
SELECT r.id, 2408, 'system', 'system', b'0', r.tenant_id
FROM `system_role` r
WHERE r.code = 'tenant_admin'
  AND r.deleted = b'0'
  AND NOT EXISTS (SELECT 1 FROM `system_role_menu` rm
                  WHERE rm.role_id = r.id AND rm.menu_id = 2408 AND rm.deleted = b'0');
