-- Foray OA 隔离验证用 BPM 业务表（上游 yudao-cloud 平台 SQL 未包含这些表）
--
-- 背景：平台表 SQL（00-yudao-schema.sql，由 docker/fetch-platform-schema.sh 下载）只有 48 张表，
-- 没有 bpm_* 业务表；ForayBpmnAutoDeployer 启动时写 bpm_process_definition_info，
-- 采购/系统模块也可能查询其余 bpm 表。缺失时 BPM 自动部署只记 error 不阻断启动，
-- 但 BPM 功能不可用。本文件由后端测试 H2 DDL（create_tables.sql / flowable/create_tables.sql）
-- 与 DO 定义整理，仅用于仓库内隔离验证，不代表上游正式迁移脚本。
-- 文件名 01- 保证在 00-yudao-schema.sql 之后、foray_*.sql 之前执行。

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `bpm_user_group` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(63) NOT NULL,
  `description` varchar(255) NOT NULL DEFAULT '',
  `status` tinyint NOT NULL DEFAULT 0,
  `user_ids` varchar(255) NOT NULL DEFAULT '[]',
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户组';

CREATE TABLE IF NOT EXISTS `bpm_category` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(63) NOT NULL,
  `code` varchar(63) NOT NULL,
  `description` varchar(255) NOT NULL DEFAULT '',
  `status` tinyint NOT NULL DEFAULT 0,
  `sort` int NOT NULL DEFAULT 0,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程分类';

CREATE TABLE IF NOT EXISTS `bpm_form` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(63) NOT NULL,
  `status` tinyint NOT NULL DEFAULT 0,
  `fields` varchar(255) NOT NULL,
  `conf` varchar(255) NOT NULL,
  `remark` varchar(255) DEFAULT NULL,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='动态表单';

CREATE TABLE IF NOT EXISTS `bpm_process_expression` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(63) NOT NULL,
  `status` tinyint NOT NULL DEFAULT 0,
  `expression` varchar(255) NOT NULL,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程表达式';

CREATE TABLE IF NOT EXISTS `bpm_process_listener` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(63) NOT NULL,
  `status` tinyint NOT NULL DEFAULT 0,
  `type` varchar(30) NOT NULL,
  `event` varchar(30) NOT NULL,
  `value_type` varchar(30) NOT NULL,
  `value` varchar(255) NOT NULL,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程监听器';

CREATE TABLE IF NOT EXISTS `bpm_oa_leave` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `type` tinyint NOT NULL,
  `reason` varchar(255) NOT NULL,
  `start_time` datetime NOT NULL,
  `end_time` datetime NOT NULL,
  `day` bigint NOT NULL,
  `status` tinyint NOT NULL,
  `process_instance_id` varchar(64) DEFAULT '',
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA 请假申请';

-- 注意：form_fields/simple_model 原为 varchar(5000/10000)，utf8mb4 下整行最大字节超过 MySQL 65535 限制
-- （ERROR 1118: Row size too large），因此使用 text（大字段行外存储），语义不变。
CREATE TABLE IF NOT EXISTS `bpm_process_definition_info` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `process_definition_id` varchar(64) NOT NULL,
  `model_id` varchar(64) NOT NULL,
  `model_type` tinyint NOT NULL,
  `category` varchar(64) DEFAULT NULL,
  `icon` varchar(512) DEFAULT NULL,
  `description` varchar(255) DEFAULT NULL,
  `form_type` tinyint DEFAULT NULL,
  `form_id` bigint DEFAULT NULL,
  `form_conf` varchar(1000) DEFAULT NULL,
  `form_fields` text DEFAULT NULL,
  `form_custom_create_path` varchar(255) DEFAULT NULL,
  `form_custom_view_path` varchar(255) DEFAULT NULL,
  `simple_model` text DEFAULT NULL,
  `visible` bit(1) NOT NULL DEFAULT b'1',
  `sort` bigint DEFAULT NULL,
  `start_user_ids` varchar(255) DEFAULT NULL,
  `start_dept_ids` varchar(255) DEFAULT NULL,
  `manager_user_ids` varchar(255) DEFAULT NULL,
  `allow_cancel_running_process` bit(1) DEFAULT NULL,
  `allow_withdraw_task` bit(1) DEFAULT NULL,
  `process_id_rule` varchar(255) DEFAULT NULL,
  `auto_approval_type` tinyint DEFAULT NULL,
  `title_setting` varchar(512) DEFAULT NULL,
  `summary_setting` varchar(512) DEFAULT NULL,
  `process_before_trigger_setting` varchar(512) DEFAULT NULL,
  `process_after_trigger_setting` varchar(512) DEFAULT NULL,
  `task_before_trigger_setting` varchar(512) DEFAULT NULL,
  `task_after_trigger_setting` varchar(512) DEFAULT NULL,
  `print_template_setting` varchar(512) DEFAULT NULL,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`),
  KEY `idx_bpm_process_definition_id` (`process_definition_id`),
  KEY `idx_bpm_model_id` (`model_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程定义扩展信息';

CREATE TABLE IF NOT EXISTS `bpm_process_instance_copy` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `start_user_id` bigint NOT NULL,
  `process_instance_name` varchar(255) DEFAULT NULL,
  `process_instance_id` varchar(64) NOT NULL,
  `process_definition_id` varchar(64) DEFAULT NULL,
  `category` varchar(64) DEFAULT NULL,
  `activity_id` varchar(64) DEFAULT NULL,
  `activity_name` varchar(255) DEFAULT NULL,
  `task_id` varchar(64) DEFAULT NULL,
  `user_id` bigint NOT NULL,
  `reason` varchar(500) DEFAULT NULL,
  `creator` varchar(64) DEFAULT '',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updater` varchar(64) DEFAULT '',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `deleted` bit(1) NOT NULL DEFAULT b'0',
  PRIMARY KEY (`id`),
  KEY `idx_bpm_copy_process_instance_id` (`process_instance_id`),
  KEY `idx_bpm_copy_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程抄送';
