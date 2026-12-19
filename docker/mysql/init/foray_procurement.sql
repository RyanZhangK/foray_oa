-- 字符集：必须显式 SET NAMES utf8mb4。
-- 少了这一行，`mysql < 本文件` 会按服务器/客户端默认字符集解读 UTF-8 字节，
-- 中文会被二次编码成「æ—¥ç¨‹」这类乱码写进库，且事后无论怎么读都是坏的。
SET NAMES utf8mb4;

-- ============================================================================
-- foray_oa 采购模块（Procurement）
-- 需求：docs/dev/demand/backend.md —— 采购申请发起 / 审批（接 BPM 组长批复）+ 发票上传管理
--
-- 设计要点（不要"顺手"改掉）：
-- 1. 金额全部由服务端计算：明细 amount = quantity(decimal(18,4)) × unit_price(decimal(18,2))，
--    单据 total_amount = 明细 amount 汇总，客户端提交的总额一律忽略。
-- 2. 单据编号规则 季节-分类缩写-流水（如 2027-BZJ-0001）：
--    foray_procurement_code_seq 以唯一键 (season, cat_abbr) + INSERT ... ON DUPLICATE KEY UPDATE
--    current_seq = LAST_INSERT_ID(current_seq + 1) 原子取号；application_no 上的唯一键是最后一道闸。
-- 3. 审批状态双源：BPM 是流程事实源，business_status 是本模块事实源，
--    只由「提交 / 回调监听 / 撤销」经带前置条件的 UPDATE 单向同步，重复回调影响 0 行即幂等。
-- 4. 发票只存 infra 文件服务的 url 与元数据，下载由服务端校验业务归属，禁止公开直链。
-- 5. 范围边界：只覆盖采购申请 / 发票，不含任何费用类单据。
-- 6. 单组织部署（yudao.tenant.enable=false），tenant_id 统一默认 1；逻辑删除用 deleted 位，
--    唯一键带上 deleted，保证"删除后可重建同编号记录"（编号本身仍由流水表保证不重）。
-- 7. 本脚本可重复执行（CREATE TABLE IF NOT EXISTS + 菜单 DELETE 后重新 INSERT）。
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 采购申请主表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_procurement_application`
(
    `id`                  bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `application_no`      varchar(64)    NOT NULL COMMENT '采购编号，规则：季节-分类缩写-4~6位流水，如 2027-BZJ-0001',
    `season`              varchar(32)    NOT NULL COMMENT '赛季，如 2027',
    `category1`           varchar(32)    NOT NULL COMMENT '一级分类名称：电机 / 标准件 / 加工件 / 电子元器件 / 线材接插件 / 工具耗材 / 其他',
    `remark`              varchar(500)            DEFAULT NULL COMMENT '申请事由 / 备注',
    `total_amount`        decimal(18, 2)          DEFAULT NULL COMMENT '合计金额（服务端按明细汇总，不接受客户端传入）',
    `business_status`     tinyint        NOT NULL DEFAULT 0 COMMENT '业务状态：0 草稿 1 已提交 2 审批中 3 已通过 4 已驳回 5 已取消 6 已采购 7 已关闭',
    `start_user_id`       bigint         NOT NULL COMMENT '申请人用户编号',
    `dept_id`             bigint                  DEFAULT NULL COMMENT '申请人部门编号（快照）',
    `dept_leader_user_id` bigint                  DEFAULT NULL COMMENT '部门负责人用户编号（快照，审批人）',
    `process_instance_id` varchar(64)             DEFAULT NULL COMMENT 'BPM 流程实例编号；提交前先用哨兵占位防重复提交，唯一键防一单多流程',
    `reason`              varchar(500)            DEFAULT NULL COMMENT '审批终结原因（驳回 / 取消说明）',
    `creator`             varchar(64)             DEFAULT '' COMMENT '创建者',
    `create_time`         datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)             DEFAULT '' COMMENT '更新者',
    `update_time`         datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             tinyint        NOT NULL DEFAULT 0    COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`           bigint         NOT NULL DEFAULT 1 COMMENT '租户编号（单组织固定 1）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_application_no` (`application_no`, `deleted`),
    -- 流程实例编号只做普通索引、不做唯一键：提交期先用哨兵 'SUBMITTING' 占位，
    -- 全局唯一键会让「两张单同时提交」直接撞键（Duplicate entry 'SUBMITTING'）。
    -- 防重复提交由 updateProcessInstanceIdIfAbsent 的 `process_instance_id IS NULL` 条件更新保证。
    KEY `idx_application_process_instance` (`process_instance_id`),
    KEY `idx_application_start_user` (`start_user_id`, `business_status`, `deleted`),
    KEY `idx_application_status` (`business_status`, `deleted`),
    KEY `idx_application_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='采购申请单';

-- ----------------------------------------------------------------------------
-- 2. 采购明细表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_procurement_item`
(
    `id`             bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `application_id` bigint         NOT NULL COMMENT '采购申请编号',
    `material_name`  varchar(128)   NOT NULL COMMENT '物料名称',
    `spec`           varchar(255)            DEFAULT NULL COMMENT '规格 / 型号',
    `unit`           varchar(32)             DEFAULT NULL COMMENT '计量单位',
    `quantity`       decimal(18, 4) NOT NULL DEFAULT 1.0000 COMMENT '数量（最多 4 位小数）',
    `unit_price`     decimal(18, 2)          DEFAULT NULL COMMENT '单价（2 位小数）',
    `amount`         decimal(18, 2)          DEFAULT NULL COMMENT '金额 = 数量 × 单价，服务端计算',
    `remark`         varchar(500)            DEFAULT NULL COMMENT '备注',
    `sort`           int            NOT NULL DEFAULT 0 COMMENT '排序值',
    `creator`        varchar(64)             DEFAULT '' COMMENT '创建者',
    `create_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`        varchar(64)             DEFAULT '' COMMENT '更新者',
    `update_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             tinyint        NOT NULL DEFAULT 0    COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`      bigint         NOT NULL DEFAULT 1 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_item_application` (`application_id`, `deleted`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='采购申请明细';

-- ----------------------------------------------------------------------------
-- 3. 采购发票表（文件本体在 infra 文件服务，这里只存 url 与元数据）
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_procurement_invoice`
(
    `id`             bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `application_id` bigint         NOT NULL COMMENT '采购申请编号',
    `invoice_type`   tinyint                 DEFAULT NULL COMMENT '发票类型：1 增值税专用发票 2 增值税普通发票 3 电子发票 9 其他',
    `invoice_no`     varchar(64)             DEFAULT NULL COMMENT '发票号码',
    `invoice_date`   date                    DEFAULT NULL COMMENT '开票日期',
    `amount`         decimal(18, 2)          DEFAULT NULL COMMENT '发票金额',
    `file_name`      varchar(255)            DEFAULT NULL COMMENT '原始文件名',
    `file_url`       varchar(512)   NOT NULL COMMENT 'infra 文件 url（服务端写入，可能为空时才落库失败，禁止客户端传入）',
    `file_size`      bigint                  DEFAULT NULL COMMENT '文件大小（字节）',
    `content_type`   varchar(128)            DEFAULT NULL COMMENT '文件 MIME 类型',
    `remark`         varchar(500)            DEFAULT NULL COMMENT '备注',
    `creator`        varchar(64)             DEFAULT '' COMMENT '创建者',
    `create_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`        varchar(64)             DEFAULT '' COMMENT '更新者',
    `update_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             tinyint        NOT NULL DEFAULT 0    COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`      bigint         NOT NULL DEFAULT 1 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_invoice_application` (`application_id`, `deleted`),
    KEY `idx_invoice_no` (`invoice_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='采购发票（仅元数据，文件走 infra FileApi）';

-- ----------------------------------------------------------------------------
-- 4. 采购编号流水表（并发取号，唯一键保证不重号）
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `foray_procurement_code_seq`
(
    `id`          bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `season`      varchar(32) NOT NULL COMMENT '赛季（seasonPart 规范化后的大写值）',
    `cat_abbr`    varchar(8)  NOT NULL COMMENT '一级分类缩写，如 BZJ',
    `current_seq` int         NOT NULL DEFAULT 0 COMMENT '当前流水号',
    `creator`     varchar(64)          DEFAULT '' COMMENT '创建者',
    `create_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`     varchar(64)          DEFAULT '' COMMENT '更新者',
    `update_time` datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             tinyint        NOT NULL DEFAULT 0    COMMENT '是否删除（逻辑删除，0 否 1 是；与 DO 的 Boolean 映射一致）',
    `tenant_id`   bigint      NOT NULL DEFAULT 1 COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_code_seq_season_abbr` (`season`, `cat_abbr`, `tenant_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='采购编号流水（季节 × 分类唯一，原子自增）';

-- ----------------------------------------------------------------------------
-- 5. 菜单与权限码
--    父菜单 id 25700；按钮权限码：
--      foray:procurement:query / create / update / delete / submit / cancel / purchase / close
--      foray:procurement:invoice:create / delete / query
--      foray:procurement:reconcile（OA-06 审批对账，仅声明、不绑定真实角色；已登记的库见
--      foray_procurement_reconcile.sql，两者保持一致）
--    审批动作不设本模块权限码：审批权由 BPM 流程「发起人部门负责人」候选人策略授予，
--    维护员即便拥有 update 权限也无法代替组长审批（前端不可直写 business_status）。
-- ----------------------------------------------------------------------------
DELETE
FROM `system_menu`
WHERE `id` BETWEEN 25700 AND 25799;

INSERT INTO `system_menu` (`id`, `name`, `permission`, `type`, `sort`, `parent_id`, `path`, `icon`, `component`,
                           `component_name`, `status`, `visible`, `keep_alive`, `always_show`, `creator`,
                           `create_time`, `updater`, `update_time`, `deleted`)
VALUES (25700, '采购管理', '', 1, 60, 0, '/foray/procurement', 'ep:shopping-cart', NULL, NULL, 0, b'1', b'1', b'1',
        'admin', NOW(), 'admin', NOW(), b'0'),
       (25701, '采购申请', 'foray:procurement:query', 2, 1, 25700, 'application', 'ep:document',
        'foray/procurement/application/index', 'ForayProcurementApplication', 0, b'1', b'1', b'1', 'admin', NOW(),
        'admin', NOW(), b'0'),
       (25702, '采购申请查询', 'foray:procurement:query', 3, 1, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25703, '采购申请新增', 'foray:procurement:create', 3, 2, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25704, '采购申请修改', 'foray:procurement:update', 3, 3, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25705, '采购申请删除', 'foray:procurement:delete', 3, 4, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25706, '采购申请提交', 'foray:procurement:submit', 3, 5, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25707, '采购申请撤销', 'foray:procurement:cancel', 3, 6, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25708, '采购完成', 'foray:procurement:purchase', 3, 7, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25709, '采购申请关闭', 'foray:procurement:close', 3, 8, 25701, '', '', '', NULL, 0, b'1', b'1', b'1', 'admin',
        NOW(), 'admin', NOW(), b'0'),
       (25710, '采购审批对账', 'foray:procurement:reconcile', 3, 9, 25701, '', '', '', NULL, 0, b'1', b'1', b'1',
        'admin', NOW(), 'admin', NOW(), b'0'),
       (25720, '发票管理', 'foray:procurement:invoice:query', 2, 2, 25700, 'invoice', 'ep:tickets',
        'foray/procurement/invoice/index', 'ForayProcurementInvoice', 0, b'1', b'1', b'1', 'admin', NOW(), 'admin',
        NOW(), b'0'),
       (25721, '发票上传', 'foray:procurement:invoice:create', 3, 1, 25720, '', '', '', NULL, 0, b'1', b'1', b'1',
        'admin', NOW(), 'admin', NOW(), b'0'),
       (25722, '发票删除', 'foray:procurement:invoice:delete', 3, 2, 25720, '', '', '', NULL, 0, b'1', b'1', b'1',
        'admin', NOW(), 'admin', NOW(), b'0'),
       (25723, '发票下载', 'foray:procurement:invoice:query', 3, 3, 25720, '', '', '', NULL, 0, b'1', b'1', b'1',
        'admin', NOW(), 'admin', NOW(), b'0');

-- ----------------------------------------------------------------------------
-- 6. 角色授权
--    角色 1 超级管理员（超级管理员本身拥有全部权限，这里不重复授权）；
--    「采购维护员」角色（code = foray_procurement）只拿维护类权限，不含任何审批/下载越权能力。
--    默认也不含业务写 submit / cancel / purchase / close（OA-07 / D3：维护不含审批，也不默认业务写）；
--    需要时由管理员在「角色管理」显式授权。foray:procurement:reconcile 同样不绑定该角色。
--
--    data_scope 取 DataScopeEnum 的 3（本部门）而非 1（全部数据）：
--    维护员只该看到本部门的采购申请，否则任何持有 foray:procurement:query 的人
--    都能翻遍全公司各部门的采购与发票记录。需要跨部门时由管理员在「角色管理」调整。
-- ----------------------------------------------------------------------------
INSERT INTO `system_role` (`id`, `name`, `code`, `sort`, `data_scope`, `data_scope_dept_ids`, `status`, `type`,
                           `remark`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT 25700, '采购维护员', 'foray_procurement', 60, 3, '', 0, 2, '维护采购申请（无审批权，仅本部门数据）', 'admin', NOW(), 'admin',
       NOW(), b'0', 1
WHERE NOT EXISTS(SELECT 1 FROM `system_role` WHERE `code` = 'foray_procurement' AND `tenant_id` = 1);

INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`,
                                `tenant_id`)
SELECT 25700, m.`id`, 'admin', NOW(), 'admin', NOW(), b'0', 1
FROM `system_menu` m
WHERE m.`id` IN (25700, 25701, 25702, 25703, 25704, 25705, 25720, 25721, 25722, 25723)
  AND NOT EXISTS(SELECT 1
                 FROM `system_role_menu` rm
                 WHERE rm.`role_id` = 25700
                   AND rm.`menu_id` = m.`id`
                   AND rm.`tenant_id` = 1);