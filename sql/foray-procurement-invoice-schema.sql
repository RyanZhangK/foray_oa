-- =====================================================================================
-- Foray 战队 OA · 采购发票表（foray_procurement_invoice）
--
-- 依据：docs/frontend-revamp/03-api-contract.md 的「发票关联」缺口（P0-3 之外的单据化补齐）。
-- 目标库：MySQL 8.0，InnoDB，utf8mb4 / utf8mb4_bin（与 foray-procurement-schema.sql 一致）。
--
-- 幂等：CREATE TABLE IF NOT EXISTS，索引随建表内联，脚本可对空库连跑两次不报错；
--       第二次执行时表已存在，整条语句被跳过，不会出现 "Duplicate key name"。
--
-- 与 foray_procurement_file 的分工：
--   foray_procurement_file 管「附件文件」（kind=1 图片补充 / kind=2 发票文件，落 infra_file.id）；
--   本表管「发票这张单据本身」——票号、金额、开票日期是与文件无关的对账口径，
--   同一张单据可能先录金额、后补扫描件，所以 file_id 允许为空。
--   两者都保留：附件区仍按 file 表列文件，金额合计按本表求和，不合并成一张表。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与核心业务表一致，**不带 tenant_id**——战队只有一个租户，foray_* 表在
--       yudao.tenant.ignore-tables 里，本表沿用同一口径。
-- =====================================================================================

CREATE TABLE IF NOT EXISTS foray_procurement_invoice (
    id             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '发票编号',
    procurement_id BIGINT        NOT NULL COMMENT '采购单编号，对应 foray_procurement.id',
    invoice_no     VARCHAR(64)   NULL DEFAULT NULL COMMENT '发票号码',
    amount         DECIMAL(12,2) NOT NULL COMMENT '发票金额',
    issued_date    DATE          NULL DEFAULT NULL COMMENT '开票日期（纯日期，不补时刻）',
    file_id        BIGINT        NULL DEFAULT NULL COMMENT '发票扫描件，对应 infra_file.id；可为空',
    remark         VARCHAR(500)  NULL DEFAULT NULL COMMENT '备注',
    creator        VARCHAR(64)   NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)   NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_procurement (procurement_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 采购发票';