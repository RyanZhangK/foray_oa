-- =============================================================================
-- Foray OA · yudao BPM 业务表（bpm_*）
--
-- 为什么单独一份：yudao 的 bpm 模块需要 6 张自己的业务表（流程定义扩展信息、
-- 分类、用户组、表单、表达式、监听器），而官方 sql/mysql/ruoyi-vue-pro.sql
-- 里**没有任何 bpm_* 建表语句**（只在 test resources 里有一份 H2 语法片段）。
-- 不补这份 DDL，任何流程部署都会在 INSERT bpm_process_definition_info 处失败。
--
-- Flowable 自己的 ACT_* 表不在这里：由 flowable.database-schema-update=true 启动时建。
--
-- 执行顺序：先 sql/foray-schema.sql（核心业务）、sql/foray-procurement-schema.sql
-- （采购）、再本文件（BPM）。本文件可重复执行（IF NOT EXISTS）。
--
-- 多租户：yudao 的 BPM 表继承 TenantBaseDO，INSERT 时会自动带 tenant_id 列。
-- 漏这列的后果是部署直接报 SQLSyntaxErrorException: Unknown column 'tenant_id' in 'field list'，
-- 且错误被 ApplicationRunner 吞成「部署失败，验收/批复端点将不可用」，启动看起来是成功的。
--
-- 说明：bpm_oa_leave 是 yudao 请假样例表，本工程不使用，故不建；
-- 其余 6 张按 DAL 层的 Bpm*DO 字段逐列还原。
-- =============================================================================

CREATE TABLE IF NOT EXISTS `bpm_process_definition_info` (
    `id`                          bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `process_definition_id`       varchar(64)  NOT NULL COMMENT '流程定义的编号',
    `model_id`                    varchar(64)  NOT NULL COMMENT '流程模型的编号',
    `model_type`                  tinyint      NOT NULL COMMENT '流程模型的类型：10 BPMN / 20 SIMPLE',
    `category`                    varchar(64)  DEFAULT NULL COMMENT '流程分类的编码',
    `icon`                        varchar(512) DEFAULT NULL COMMENT '流程图标',
    `description`                 varchar(255) DEFAULT NULL COMMENT '流程描述',
    `form_type`                   tinyint      DEFAULT NULL COMMENT '表单类型：10 流程表单 / 20 业务表单',
    `form_id`                     bigint       DEFAULT NULL COMMENT '表单编号（form_type=10 时使用）',
    `form_conf`                   text         DEFAULT NULL COMMENT '表单配置（JSON）',
    `form_fields`                 text         DEFAULT NULL COMMENT '表单项配置（JSON 数组）',
    `form_custom_create_path`     varchar(255) DEFAULT NULL COMMENT '自定义表单的提交路径',
    `form_custom_view_path`       varchar(255) DEFAULT NULL COMMENT '自定义表单的查看路径',
    `simple_model`                mediumtext    DEFAULT NULL COMMENT '仿钉钉流程设计器模型数据（JSON）',
    `visible`                     bit(1)       NOT NULL DEFAULT b'1' COMMENT '是否可见',
    `sort`                        bigint       DEFAULT NULL COMMENT '排序值（用创建时间戳兜底）',
    `start_user_ids`              varchar(255) DEFAULT NULL COMMENT '可发起用户编号数组（逗号分隔）',
    `start_dept_ids`              varchar(255) DEFAULT NULL COMMENT '可发起部门编号数组（逗号分隔）',
    `manager_user_ids`            varchar(255) DEFAULT NULL COMMENT '可管理用户编号数组（逗号分隔）',
    `allow_cancel_running_process` bit(1)      DEFAULT NULL COMMENT '允许撤销审批中的申请',
    `allow_withdraw_task`         bit(1)       DEFAULT NULL COMMENT '允许审批人撤回任务',
    `process_id_rule`             varchar(255) DEFAULT NULL COMMENT '流程编号规则（JSON）',
    `auto_approval_type`          tinyint      DEFAULT NULL COMMENT '自动去重类型',
    `title_setting`               varchar(512) DEFAULT NULL COMMENT '标题设置（JSON）',
    `summary_setting`             varchar(512) DEFAULT NULL COMMENT '摘要设置（JSON）',
    `process_before_trigger_setting` varchar(512) DEFAULT NULL COMMENT '流程前置通知设置（JSON）',
    `process_after_trigger_setting`  varchar(512) DEFAULT NULL COMMENT '流程后置通知设置（JSON）',
    `task_before_trigger_setting` varchar(512) DEFAULT NULL COMMENT '任务前置通知设置（JSON）',
    `task_after_trigger_setting`  varchar(512) DEFAULT NULL COMMENT '任务后置通知设置（JSON）',
    `print_template_setting`      varchar(512) DEFAULT NULL COMMENT '自定义打印模板设置（JSON）',
    `creator`                     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time`                 datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time`                 datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_pdi_process_definition_id` (`process_definition_id`),
    KEY `idx_bpm_pdi_model_id` (`model_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 流程定义扩展信息';

CREATE TABLE IF NOT EXISTS `bpm_category` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '分类编号',
    `name`        varchar(63)  NOT NULL COMMENT '分类名',
    `code`        varchar(63)  NOT NULL COMMENT '分类编码',
    `description` varchar(255) DEFAULT NULL COMMENT '分类描述',
    `status`      tinyint      NOT NULL COMMENT '状态：0 开启 / 1 关闭',
    `sort`        int          NOT NULL DEFAULT 0 COMMENT '排序',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_category_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 流程分类';

CREATE TABLE IF NOT EXISTS `bpm_user_group` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name`        varchar(63)  NOT NULL COMMENT '组名',
    `description` varchar(255) DEFAULT NULL COMMENT '描述',
    `status`      tinyint      NOT NULL COMMENT '状态：0 开启 / 1 关闭',
    `user_ids`    varchar(255) DEFAULT NULL COMMENT '成员用户编号数组（逗号分隔）',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_user_group_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 用户组';

CREATE TABLE IF NOT EXISTS `bpm_form` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '表单编号',
    `name`        varchar(63)  NOT NULL COMMENT '表单名',
    `status`      tinyint      NOT NULL COMMENT '状态：0 开启 / 1 关闭',
    `conf`        longtext     NOT NULL COMMENT '表单的配置（JSON）',
    `fields`      longtext     NOT NULL COMMENT '表单项的数组（JSON）',
    `remark`      varchar(255) DEFAULT NULL COMMENT '备注',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_form_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 流程表单';

CREATE TABLE IF NOT EXISTS `bpm_process_expression` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name`        varchar(63)  NOT NULL COMMENT '表达式名字',
    `status`      tinyint      NOT NULL COMMENT '状态：0 开启 / 1 关闭',
    `expression`  varchar(1024) NOT NULL COMMENT '表达式内容',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_process_expression_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 流程表达式';

CREATE TABLE IF NOT EXISTS `bpm_process_listener` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name`        varchar(63)  NOT NULL COMMENT '监听器名字',
    `status`      tinyint      NOT NULL COMMENT '状态：0 开启 / 1 关闭',
    `type`        varchar(63)  NOT NULL COMMENT '监听器类型',
    `event`       varchar(63)  NOT NULL COMMENT '监听事件',
    `value_type`  varchar(63)  NOT NULL COMMENT '值类型',
    `value`       varchar(1024) NOT NULL COMMENT '值',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`   bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_bpm_process_listener_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='BPM 流程监听器';