-- ============================================================================
-- Foray OA 采购资金（OA25–29）表 / 菜单权限 / 角色 / 通知模板
-- 执行顺序：必须在 sql/mysql/foray_procurement.sql 之后（后者会 DELETE 菜单 25700–25799）。
-- 可重复执行；只清理本文件负责的 25730–25753、旧 25708 与角色 25701–25704 授权。
-- ============================================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `foray_procurement_purchase`
(
    `id`                 bigint         NOT NULL AUTO_INCREMENT,
    `purchase_no`        varchar(32)    NOT NULL,
    `application_id`     bigint         NOT NULL,
    `approved_amount`    decimal(18, 2) NOT NULL DEFAULT 0,
    `actual_amount`      decimal(18, 2) NOT NULL DEFAULT 0,
    `purchaser_user_id`  bigint                  DEFAULT NULL,
    `purchaser_name`     varchar(64)             DEFAULT NULL,
    `purchase_date`      date           NOT NULL,
    `pay_method`         varchar(16)    NOT NULL,
    `status`             varchar(16)    NOT NULL DEFAULT 'ACTIVE',
    `cancel_reason`      varchar(500)            DEFAULT NULL,
    `cancel_time`        datetime                DEFAULT NULL,
    `cancelled_by`       bigint                  DEFAULT NULL,
    `cancelled_by_name`  varchar(64)             DEFAULT NULL,
    `invoice_ids`        varchar(512)            DEFAULT NULL,
    `remark`             varchar(500)            DEFAULT NULL,
    `request_id`         varchar(64)             DEFAULT NULL,
    `request_hash`       char(64)                DEFAULT NULL,
    `creator`            varchar(64)             DEFAULT '',
    `create_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`            varchar(64)             DEFAULT '',
    `update_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`            tinyint        NOT NULL DEFAULT 0,
    `tenant_id`          bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_purchase_no` (`tenant_id`, `purchase_no`),
    KEY `idx_fund_purchase_app` (`tenant_id`, `application_id`, `status`),
    KEY `idx_fund_purchase_purchaser` (`tenant_id`, `purchaser_user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '实际采购批次';

CREATE TABLE IF NOT EXISTS `foray_procurement_payment`
(
    `id`              bigint         NOT NULL AUTO_INCREMENT,
    `purchase_id`     bigint         NOT NULL,
    `application_id`  bigint         NOT NULL,
    `source_type`     varchar(16)    NOT NULL,
    `payer_user_id`   bigint                  DEFAULT NULL,
    `payer_name`      varchar(64)             DEFAULT NULL,
    `payer_dept_id`   bigint                  DEFAULT NULL,
    `payer_dept_name` varchar(128)            DEFAULT NULL,
    `amount`          decimal(18, 2) NOT NULL,
    `reversed_amount` decimal(18, 2) NOT NULL DEFAULT 0,
    `paid_at`         datetime       NOT NULL,
    `order_no`        varchar(128)            DEFAULT NULL,
    `remark`          varchar(500)            DEFAULT NULL,
    `creator`         varchar(64)             DEFAULT '',
    `create_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`         varchar(64)             DEFAULT '',
    `update_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         tinyint        NOT NULL DEFAULT 0,
    `tenant_id`       bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    KEY `idx_fund_payment_purchase` (`tenant_id`, `purchase_id`),
    KEY `idx_fund_payment_app` (`tenant_id`, `application_id`),
    KEY `idx_fund_payment_payer` (`tenant_id`, `payer_user_id`, `paid_at`),
    KEY `idx_fund_payment_dept` (`tenant_id`, `payer_dept_id`, `paid_at`),
    KEY `idx_fund_payment_paid_at` (`tenant_id`, `paid_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '实际支付（核算单元）';

CREATE TABLE IF NOT EXISTS `foray_procurement_repayment`
(
    `id`              bigint         NOT NULL AUTO_INCREMENT,
    `repayment_no`    varchar(32)    NOT NULL,
    `payer_user_id`   bigint         NOT NULL,
    `payer_name`      varchar(64)             DEFAULT NULL,
    `handler_user_id` bigint         NOT NULL,
    `handler_name`    varchar(64)             DEFAULT NULL,
    `repayment_date`  date           NOT NULL,
    `total_amount`    decimal(18, 2) NOT NULL,
    `status`          varchar(24)    NOT NULL DEFAULT 'PENDING_CONFIRM',
    `remark`          varchar(500)            DEFAULT NULL,
    `request_id`      varchar(64)             DEFAULT NULL,
    `request_hash`    char(64)                DEFAULT NULL,
    `creator`         varchar(64)             DEFAULT '',
    `create_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`         varchar(64)             DEFAULT '',
    `update_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         tinyint        NOT NULL DEFAULT 0,
    `tenant_id`       bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_repayment_no` (`tenant_id`, `repayment_no`),
    KEY `idx_fund_repayment_payer` (`tenant_id`, `payer_user_id`, `status`),
    KEY `idx_fund_repayment_confirmer` (`tenant_id`, `handler_user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '归还登记';

CREATE TABLE IF NOT EXISTS `foray_procurement_repayment_item`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT,
    `repayment_id`     bigint         NOT NULL,
    `payment_id`       bigint         NOT NULL,
    `application_id`   bigint         NOT NULL,
    `purchase_id`      bigint         NOT NULL,
    `amount`           decimal(18, 2) NOT NULL,
    `confirmed_amount` decimal(18, 2) NOT NULL DEFAULT 0,
    `reversed_amount`  decimal(18, 2) NOT NULL DEFAULT 0,
    `voided_amount`    decimal(18, 2) NOT NULL DEFAULT 0,
    `creator`          varchar(64)             DEFAULT '',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`          varchar(64)             DEFAULT '',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          tinyint        NOT NULL DEFAULT 0,
    `tenant_id`        bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_repayment_item` (`tenant_id`, `repayment_id`, `payment_id`),
    KEY `idx_fund_repayment_item_payment` (`tenant_id`, `payment_id`),
    KEY `idx_fund_repayment_item_app` (`tenant_id`, `application_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '归还明细';

CREATE TABLE IF NOT EXISTS `foray_procurement_refund`
(
    `id`             bigint         NOT NULL AUTO_INCREMENT,
    `refund_no`      varchar(32)    NOT NULL,
    `application_id` bigint                  DEFAULT NULL,
    `refund_date`    date           NOT NULL,
    `total_amount`   decimal(18, 2) NOT NULL,
    `reason`         varchar(500)   NOT NULL,
    `remark`         varchar(500)            DEFAULT NULL,
    `request_id`     varchar(64)             DEFAULT NULL,
    `request_hash`   char(64)                DEFAULT NULL,
    `creator`        varchar(64)             DEFAULT '',
    `create_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`        varchar(64)             DEFAULT '',
    `update_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        tinyint        NOT NULL DEFAULT 0,
    `tenant_id`      bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_refund_no` (`tenant_id`, `refund_no`),
    KEY `idx_fund_refund_app` (`tenant_id`, `application_id`, `refund_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '退款登记';

CREATE TABLE IF NOT EXISTS `foray_procurement_refund_item`
(
    `id`              bigint         NOT NULL AUTO_INCREMENT,
    `refund_id`       bigint         NOT NULL,
    `payment_id`      bigint         NOT NULL,
    `purchase_id`     bigint         NOT NULL,
    `application_id`  bigint         NOT NULL,
    `source_type`     varchar(16)    NOT NULL,
    `payer_user_id`   bigint                  DEFAULT NULL,
    `payer_name`      varchar(64)             DEFAULT NULL,
    `amount`          decimal(18, 2) NOT NULL,
    `reversed_amount` decimal(18, 2) NOT NULL DEFAULT 0,
    `creator`         varchar(64)             DEFAULT '',
    `create_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`         varchar(64)             DEFAULT '',
    `update_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`         tinyint        NOT NULL DEFAULT 0,
    `tenant_id`       bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_refund_item` (`tenant_id`, `refund_id`, `payment_id`),
    KEY `idx_fund_refund_item_payment` (`tenant_id`, `payment_id`),
    KEY `idx_fund_refund_item_app` (`tenant_id`, `application_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '退款明细';

CREATE TABLE IF NOT EXISTS `foray_procurement_fund_ledger`
(
    `id`                        bigint         NOT NULL AUTO_INCREMENT,
    `biz_type`                  varchar(48)    NOT NULL,
    `application_id`            bigint                  DEFAULT NULL,
    `purchase_id`               bigint                  DEFAULT NULL,
    `payment_id`                bigint                  DEFAULT NULL,
    `repayment_id`              bigint                  DEFAULT NULL,
    `repayment_item_id`         bigint                  DEFAULT NULL,
    `refund_id`                 bigint                  DEFAULT NULL,
    `refund_item_id`            bigint                  DEFAULT NULL,
    `receivable_return_id`      bigint                  DEFAULT NULL,
    `receivable_return_item_id` bigint                  DEFAULT NULL,
    `original_entry_id`         bigint                  DEFAULT NULL,
    `reversal_of_id`            bigint                  DEFAULT NULL,
    `reversed_amount`           decimal(18, 2) NOT NULL DEFAULT 0,
    `operator_id`               bigint         NOT NULL,
    `operator_name`             varchar(64)             DEFAULT NULL,
    `operate_time`              datetime       NOT NULL,
    `amount`                    decimal(18, 2) NOT NULL DEFAULT 0,
    `reason`                    varchar(500)            DEFAULT NULL,
    `voucher_ids`               varchar(512)            DEFAULT NULL,
    `result`                    varchar(16)    NOT NULL DEFAULT 'SUCCESS',
    `request_id`                varchar(64)             DEFAULT NULL,
    `request_hash`              char(64)                DEFAULT NULL,
    `creator`                   varchar(64)             DEFAULT '',
    `create_time`               datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`                   varchar(64)             DEFAULT '',
    `update_time`               datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`                   tinyint        NOT NULL DEFAULT 0,
    `tenant_id`                 bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    KEY `idx_fund_ledger_app` (`tenant_id`, `application_id`),
    KEY `idx_fund_ledger_payment` (`tenant_id`, `payment_id`),
    KEY `idx_fund_ledger_repayment` (`tenant_id`, `repayment_id`),
    KEY `idx_fund_ledger_refund` (`tenant_id`, `refund_id`),
    KEY `idx_fund_ledger_return` (`tenant_id`, `receivable_return_id`),
    KEY `idx_fund_ledger_target` (`tenant_id`, `original_entry_id`),
    KEY `idx_fund_ledger_time` (`tenant_id`, `operate_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '资金永久流水（只追加）';

CREATE TABLE IF NOT EXISTS `foray_procurement_reconciliation`
(
    `id`                bigint         NOT NULL AUTO_INCREMENT,
    `type`              varchar(32)    NOT NULL,
    `application_id`    bigint                  DEFAULT NULL,
    `payment_id`        bigint                  DEFAULT NULL,
    `repayment_id`      bigint                  DEFAULT NULL,
    `refund_id`         bigint                  DEFAULT NULL,
    `refund_item_id`    bigint                  DEFAULT NULL,
    `amount`            decimal(18, 2) NOT NULL,
    `status`            varchar(16)    NOT NULL DEFAULT 'OPEN',
    `reason`            varchar(500)            DEFAULT NULL,
    `created_by`        bigint                  DEFAULT NULL,
    `created_by_name`   varchar(64)             DEFAULT NULL,
    `resolution`        varchar(16)             DEFAULT NULL,
    `resolution_reason` varchar(500)            DEFAULT NULL,
    `resolved_by`       bigint                  DEFAULT NULL,
    `resolved_by_name`  varchar(64)             DEFAULT NULL,
    `resolve_time`      datetime                DEFAULT NULL,
    `creator`           varchar(64)             DEFAULT '',
    `create_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`           varchar(64)             DEFAULT '',
    `update_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`           tinyint        NOT NULL DEFAULT 0,
    `tenant_id`         bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    KEY `idx_fund_reconcile_app` (`tenant_id`, `application_id`, `status`),
    KEY `idx_fund_reconcile_payment` (`tenant_id`, `payment_id`, `status`),
    KEY `idx_fund_reconcile_repayment` (`tenant_id`, `repayment_id`, `status`),
    KEY `idx_fund_reconcile_refund` (`tenant_id`, `refund_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '资金对账记录（仅冻结/应收，无核销）';

CREATE TABLE IF NOT EXISTS `foray_procurement_fund_voucher`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT,
    `application_id`   bigint                  DEFAULT NULL,
    `biz_type`         varchar(32)             DEFAULT NULL,
    `biz_id`           bigint                  DEFAULT NULL,
    `file_name`        varchar(255)            DEFAULT NULL,
    `file_url`         varchar(512)   NOT NULL,
    `content_type`     varchar(128)            DEFAULT NULL,
    `file_size`        bigint                  DEFAULT NULL,
    `uploader_user_id` bigint         NOT NULL,
    `uploader_name`    varchar(64)             DEFAULT NULL,
    `remark`           varchar(500)            DEFAULT NULL,
    `creator`          varchar(64)             DEFAULT '',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`          varchar(64)             DEFAULT '',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          tinyint        NOT NULL DEFAULT 0,
    `tenant_id`        bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    KEY `idx_fund_voucher_biz` (`tenant_id`, `biz_type`, `biz_id`),
    KEY `idx_fund_voucher_app` (`tenant_id`, `application_id`),
    KEY `idx_fund_voucher_uploader` (`tenant_id`, `uploader_user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '资金凭证元数据';

CREATE TABLE IF NOT EXISTS `foray_procurement_fund_idempotency`
(
    `id`          bigint       NOT NULL AUTO_INCREMENT,
    `operator_id` bigint       NOT NULL,
    `biz_domain`  varchar(48)  NOT NULL,
    `request_key` varchar(64)  NOT NULL,
    `request_hash` char(64)    NOT NULL,
    `result_type` varchar(32)           DEFAULT NULL,
    `result_id`   bigint                DEFAULT NULL,
    `creator`     varchar(64)           DEFAULT '',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`     varchar(64)           DEFAULT '',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`     tinyint      NOT NULL DEFAULT 0,
    `tenant_id`   bigint       NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_idempotency` (`tenant_id`, `operator_id`, `biz_domain`, `request_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '资金写幂等记录';

CREATE TABLE IF NOT EXISTS `foray_procurement_receivable_return`
(
    `id`            bigint         NOT NULL AUTO_INCREMENT,
    `return_no`     varchar(32)    NOT NULL,
    `payer_user_id` bigint         NOT NULL,
    `payer_name`    varchar(64)             DEFAULT NULL,
    `return_date`   date           NOT NULL,
    `total_amount`  decimal(18, 2) NOT NULL,
    `status`        varchar(24)    NOT NULL DEFAULT 'PENDING_CONFIRM',
    `voucher_file_ids` varchar(512) NOT NULL,
    `remark`        varchar(500)            DEFAULT NULL,
    `request_id`    varchar(64)             DEFAULT NULL,
    `request_hash`  char(64)                DEFAULT NULL,
    `creator`       varchar(64)             DEFAULT '',
    `create_time`   datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`       varchar(64)             DEFAULT '',
    `update_time`   datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       tinyint        NOT NULL DEFAULT 0,
    `tenant_id`     bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_return_no` (`tenant_id`, `return_no`),
    KEY `idx_fund_return_payer` (`tenant_id`, `payer_user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '应退返还登记';

CREATE TABLE IF NOT EXISTS `foray_procurement_receivable_return_item`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT,
    `return_id`        bigint         NOT NULL,
    `payment_id`       bigint         NOT NULL,
    `application_id`   bigint         NOT NULL,
    `purchase_id`      bigint         NOT NULL,
    `amount`           decimal(18, 2) NOT NULL,
    `confirmed_amount` decimal(18, 2) NOT NULL DEFAULT 0,
    `reversed_amount`  decimal(18, 2) NOT NULL DEFAULT 0,
    `voided_amount`    decimal(18, 2) NOT NULL DEFAULT 0,
    `creator`          varchar(64)             DEFAULT '',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`          varchar(64)             DEFAULT '',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`          tinyint        NOT NULL DEFAULT 0,
    `tenant_id`        bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_return_item` (`tenant_id`, `return_id`, `payment_id`),
    KEY `idx_fund_return_item_payment` (`tenant_id`, `payment_id`),
    KEY `idx_fund_return_item_app` (`tenant_id`, `application_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '应退返还明细';

CREATE TABLE IF NOT EXISTS `foray_procurement_purchaser_designation`
(
    `id`                   bigint         NOT NULL AUTO_INCREMENT,
    `application_id`       bigint         NOT NULL,
    `purchaser_user_id`    bigint         NOT NULL,
    `purchaser_name`       varchar(64)             DEFAULT NULL,
    `status`               varchar(16)    NOT NULL,
    `active_slot`          tinyint                 DEFAULT NULL,
    `set_by_user_id`       bigint         NOT NULL,
    `set_by_user_name`     varchar(64)             DEFAULT NULL,
    `set_time`             datetime       NOT NULL,
    `set_reason`           varchar(500)            DEFAULT NULL,
    `ended_by_user_id`     bigint                  DEFAULT NULL,
    `ended_by_user_name`   varchar(64)             DEFAULT NULL,
    `ended_time`           datetime                DEFAULT NULL,
    `end_reason`           varchar(500)            DEFAULT NULL,
    `creator`              varchar(64)             DEFAULT '',
    `create_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updater`              varchar(64)             DEFAULT '',
    `update_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`              tinyint        NOT NULL DEFAULT 0,
    `tenant_id`            bigint         NOT NULL DEFAULT 1,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_fund_designation_active` (`tenant_id`, `application_id`, `active_slot`),
    KEY `idx_fund_designation_app` (`tenant_id`, `application_id`, `status`),
    KEY `idx_fund_designation_purchaser` (`tenant_id`, `purchaser_user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '申请维度实际采购人指定历史';

-- ----------------------------------------------------------------------------
-- 菜单 25730–25753（父菜单 25701 采购申请），删除旧 25708 及其授权
-- ----------------------------------------------------------------------------
DELETE FROM `system_role_menu` WHERE `menu_id` IN (25708, 25730, 25731, 25732, 25733, 25734, 25735, 25736, 25737, 25738, 25739, 25740, 25741, 25742, 25743, 25744, 25745, 25746, 25747, 25748, 25749, 25750, 25751, 25752, 25753);
DELETE FROM `system_menu` WHERE `id` BETWEEN 25730 AND 25753;
DELETE FROM `system_menu` WHERE `id` = 25708;
INSERT INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`, `component`, `component_name`, `status`, `visible`, `keep_alive`, `always_show`, `creator`, `create_time`, `updater`, `update_time`, `deleted`)
VALUES
 (25730, '实际采购登记', 'foray:procurement:payment:register', 3, 10, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25731, '全队垫付查询', 'foray:procurement:advance:query', 3, 11, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25732, '归还查询', 'foray:procurement:repayment:query', 3, 12, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25733, '归还登记', 'foray:procurement:repayment:create', 3, 13, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25734, '归还确认（保留）', 'foray:procurement:repayment:confirm', 3, 14, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25735, '归还异议（保留）', 'foray:procurement:repayment:object', 3, 15, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25736, '归还异议撤回（保留）', 'foray:procurement:repayment:withdraw', 3, 16, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25737, '归还作废', 'foray:procurement:repayment:void', 3, 17, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25738, '退款查询', 'foray:procurement:refund:query', 3, 18, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25739, '退款登记', 'foray:procurement:refund:create', 3, 19, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25740, '对账查询', 'foray:procurement:reconcile:query', 3, 20, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25741, '对账处理', 'foray:procurement:reconcile:resolve', 3, 21, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25742, '资金台账查询', 'foray:procurement:ledger:query', 3, 22, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25743, '资金冲销', 'foray:procurement:ledger:reverse', 3, 23, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25744, '资金统计查询', 'foray:procurement:stats:query', 3, 24, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25745, '资金统计导出', 'foray:procurement:stats:export', 3, 25, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25746, '资金凭证上传', 'foray:procurement:attachment:upload', 3, 26, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25747, '资金凭证下载', 'foray:procurement:attachment:download', 3, 27, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25748, '采购批次取消', 'foray:procurement:purchase:cancel', 3, 28, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25749, '应退返还登记', 'foray:procurement:receivable:return:create', 3, 29, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25750, '应退返还确认', 'foray:procurement:receivable:return:confirm', 3, 30, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25751, '应退返还在途作废', 'foray:procurement:receivable:return:void', 3, 31, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25752, '应退返还查询', 'foray:procurement:receivable:return:query', 3, 32, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'),
 (25753, '指定实际采购人', 'foray:procurement:purchaser:designate', 3, 33, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0');

-- ----------------------------------------------------------------------------
-- 角色 25701–25704；25700 追加 25730（不含 25708）
-- ----------------------------------------------------------------------------
INSERT INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`, `status`, `type`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25701, '财务', 'foray_finance', 61, 1, '', 0, 2, 'Foray 资金财务（读写/取消/应退/指定）', 'admin', NOW(), 'admin', NOW(), b'0', 1
WHERE NOT EXISTS (SELECT 1 FROM `system_role` WHERE `code` = 'foray_finance' AND `tenant_id` = 1);
INSERT INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`, `status`, `type`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25702, '队长（资金只读）', 'foray_team_leader', 62, 1, '', 0, 2, 'Foray 资金队长只读', 'admin', NOW(), 'admin', NOW(), b'0', 1
WHERE NOT EXISTS (SELECT 1 FROM `system_role` WHERE `code` = 'foray_team_leader' AND `tenant_id` = 1);
INSERT INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`, `status`, `type`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25703, '资金经办', 'foray_finance_handler', 63, 1, '', 0, 2, 'Foray 资金经办（归还登记/本人范围）', 'admin', NOW(), 'admin', NOW(), b'0', 1
WHERE NOT EXISTS (SELECT 1 FROM `system_role` WHERE `code` = 'foray_finance_handler' AND `tenant_id` = 1);
INSERT INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`, `status`, `type`, `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25704, '资金成员', 'foray_finance_member', 64, 1, '', 0, 2, 'Foray 资金成员（登记/本人范围）', 'admin', NOW(), 'admin', NOW(), b'0', 1
WHERE NOT EXISTS (SELECT 1 FROM `system_role` WHERE `code` = 'foray_finance_member' AND `tenant_id` = 1);

DELETE FROM `system_role_menu` WHERE `role_id` IN (25701, 25702, 25703, 25704);
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25701, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1 FROM `system_menu` m WHERE m.`id` IN (25700, 25701, 25730, 25731, 25732, 25733, 25737, 25738, 25739, 25740, 25741, 25742, 25743, 25744, 25745, 25746, 25747, 25748, 25749, 25750, 25751, 25752, 25753);
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25702, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1 FROM `system_menu` m WHERE m.`id` IN (25700, 25701, 25731, 25732, 25738, 25740, 25742, 25744, 25745, 25747, 25752);
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25703, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1 FROM `system_menu` m WHERE m.`id` IN (25700, 25701, 25732, 25733, 25746, 25747);
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25704, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1 FROM `system_menu` m WHERE m.`id` IN (25700, 25701, 25730, 25732, 25746, 25747);

INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25700, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1 FROM `system_menu` m
WHERE m.`id` = 25730 AND NOT EXISTS (SELECT 1 FROM `system_role_menu` rm WHERE rm.`role_id` = 25700 AND rm.`menu_id` = 25730 AND rm.`tenant_id` = 1);
DELETE FROM `system_role_menu` WHERE `role_id` = 25700 AND `menu_id` = 25708;

-- ----------------------------------------------------------------------------
-- 通知模板：归还登记后给付款人（待确认到账）
-- ----------------------------------------------------------------------------
INSERT INTO `system_notify_template` (`name`, `code`, `nickname`, `content`, `type`, `params`, `status`, `remark`, `creator`, `updater`)
SELECT 'Foray 资金归还到账确认', 'foray_finance_repayment_confirm', '系统通知',
       '财务已登记归还 ¥{amount}（归还日期 {repaymentDate}），请确认是否到账。', 1,
       '["amount","repaymentDate","repaymentId"]', 0, 'Foray 采购资金归还登记通知付款人确认到账', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_notify_template` WHERE `code` = 'foray_finance_repayment_confirm');
