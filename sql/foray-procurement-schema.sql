-- =====================================================================================
-- Foray 战队 OA · 物资采购表（foray-module-procurement）
--
-- 依据：docs/stage0-field-mapping.md 第 2.8 节（procurement → foray_procurement + 附件子表）、
--       第 3.1 节（附件复用 infra_file）与 3.3 节（写权限表）。
-- 目标库：MySQL 8.0，InnoDB，utf8mb4 / utf8mb4_bin（与 foray-schema.sql 一致）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，
--       因此本脚本可重复执行且不会报 "Duplicate key name"。
--
-- 与 foray-schema.sql 的关系：本文件只负责采购域，独立于核心业务脚本，
--       便于运维按域执行；两个文件都可在空库上直接跑，顺序先后不影响结果
--       （采购表不引用 foray_task / foray_project）。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与核心业务表一致，**不带 tenant_id**——战队只有一个租户，
--       租户隔离由 yudao 侧承担，foray_* 表在 yudao.tenant.ignore-tables 里。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 采购单 foray_procurement
--
--    三处刻意的设计：
--      1) total_price 是服务端算出来的快照（unit_price * quantity），不是公式列：
--         旧门户用飞书公式列，导出时拿不到稳定值；落快照后对账才有唯一答案。
--      2) purchase_date 是纯 DATE，不做「补零到 00:00」——采购日期本身没有时刻语义。
--      3) leader_approval 是唯一受限列（只有组长可改），但它仍然是普通列，
--         管控落在服务层与 BPM 审批，不在数据库里做行级约束。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_procurement (
    id                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '采购单编号',
    name              VARCHAR(200)  NOT NULL COMMENT '采购物资名称',
    purchase_link     VARCHAR(500)  NULL DEFAULT NULL COMMENT '购物链接（避开 SQL 关键字 link）',
    purpose           VARCHAR(500)  NULL DEFAULT NULL COMMENT '用途说明',
    leader_approval   BIT(1)        NOT NULL DEFAULT b'0' COMMENT '组长批复：只有组长可改',
    purchased         BIT(1)        NOT NULL DEFAULT b'0' COMMENT '已采购',
    invoice_done      BIT(1)        NOT NULL DEFAULT b'0' COMMENT '发票已开',
    season            VARCHAR(16)   NOT NULL COMMENT '赛季：2026赛季/2027赛季/2028赛季',
    category1         VARCHAR(16)   NOT NULL COMMENT '一级分类：电机/标准件/加工件/电子元器件/线材接插件/工具耗材/其他',
    category2         VARCHAR(32)   NULL DEFAULT NULL COMMENT '二级分类：43 个平铺选项，按一级分类联动',
    code              VARCHAR(20)   NOT NULL COMMENT '采购编号：<赛季>-<分类缩写>-<4位流水>，服务端生成',
    purchase_date     DATE          NULL DEFAULT NULL COMMENT '采购日期（纯日期，不补时刻）',
    unit_price        DECIMAL(12,2) NULL DEFAULT NULL COMMENT '单价',
    quantity          DECIMAL(12,2) NULL DEFAULT 1.00 COMMENT '数量，缺省 1',
    total_price       DECIMAL(12,2) NULL DEFAULT NULL COMMENT '总价快照 = unit_price * quantity，服务端计算',
    purchaser_user_id BIGINT        NULL DEFAULT NULL COMMENT '采购人用户编号，对应 system_users.id',
    creator           VARCHAR(64)   NULL DEFAULT '' COMMENT '创建者',
    create_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater           VARCHAR(64)   NULL DEFAULT '' COMMENT '更新者',
    update_time       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted           BIT(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_procurement_code (code),
    KEY idx_foray_procurement_season (season),
    KEY idx_foray_procurement_category (category1, category2),
    KEY idx_foray_procurement_purchaser (purchaser_user_id),
    KEY idx_foray_procurement_purchase_date (purchase_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 物资采购单';

-- -------------------------------------------------------------------------------------
-- 2. 采购申请组别 foray_procurement_group
--    旧门户 groups 是多选（一组可跨组申请），拆成子表；同一采购单同一组只能有一条。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_procurement_group (
    id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    procurement_id BIGINT      NOT NULL COMMENT '采购单编号',
    dept_id        BIGINT      NOT NULL COMMENT '申请组部门编号，对应 system_dept.id',
    creator        VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_procurement_group (procurement_id, dept_id, deleted),
    KEY idx_foray_procurement_group_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 采购申请组别';

-- -------------------------------------------------------------------------------------
-- 3. 采购附件 foray_procurement_file
--    kind：1 图片补充 / 2 发票文件（2 额外允许 pdf）。
--    file_id 指向 infra_file.id；迁移时只留名字的占位行 file_id 为空、legacy_name 有值，
--    数据质量页据此提示「附件需重传」（审计 P1-1 的落点）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_procurement_file (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    procurement_id BIGINT       NOT NULL COMMENT '采购单编号',
    file_id        BIGINT       NULL DEFAULT NULL COMMENT 'infra_file.id；迁移占位行为空',
    kind           TINYINT      NOT NULL DEFAULT 1 COMMENT '类型：1 图片补充 / 2 发票文件',
    legacy_name    VARCHAR(255) NULL DEFAULT NULL COMMENT '迁移时只有文件名、无法下载的占位名',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_procurement_file_proc (procurement_id, kind),
    KEY idx_foray_procurement_file_file (file_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 采购附件';

-- -------------------------------------------------------------------------------------
-- 4. 采购审批日志 foray_procurement_approve_log
--    每次组长批复（通过 / 退回 / 撤回）都留一行，附流程实例编号。
--    与事项的 foray_task_accept_log 同构：审批结论进日志，业务列只存当前态。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_procurement_approve_log (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    procurement_id    BIGINT       NOT NULL COMMENT '采购单编号',
    result            TINYINT      NOT NULL COMMENT '结论：1 通过 / 2 退回 / 3 撤回',
    comment           VARCHAR(500) NULL DEFAULT NULL COMMENT '审批意见',
    operator_id       BIGINT       NOT NULL COMMENT '操作人用户编号',
    operate_time      DATETIME(3)  NOT NULL COMMENT '操作时间（毫秒精度，与事项验收日志一致）',
    process_instance_id VARCHAR(64) NULL DEFAULT NULL COMMENT 'Flowable 流程实例编号，手工改列时为 NULL',
    creator           VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater           VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted           BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_procurement_approve_log_proc (procurement_id, operate_time),
    KEY idx_foray_procurement_approve_log_operator (operator_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 采购审批日志';

-- -------------------------------------------------------------------------------------
-- 5. 采购编号流水 foray_proc_code_seq
--    旧实现「读飞书整表取最大号 + 1」在并发下会撞号（审计已知问题）。
--    新实现：同事务内 SELECT ... FOR UPDATE 拿 next_val，拼号后再 UPDATE next_val = next_val + 1。
--    主键 (season, cat_abbr) —— 赛季与分类缩写共同决定一条独立流水。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_proc_code_seq (
    season     VARCHAR(16) NOT NULL COMMENT '赛季段（已去「赛季」后缀），例如 2027',
    cat_abbr   VARCHAR(4)  NOT NULL COMMENT '分类缩写：DJ/BZJ/JGJ/DZ/XC/GJ/QT',
    next_val   INT         NOT NULL DEFAULT 1 COMMENT '下一个可用流水号，从 1 开始',
    create_time DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (season, cat_abbr)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 采购编号流水';