-- =====================================================================================
-- Foray OA · 阶段 6「管理中心 · 操作审计」（0 张表 → 1 张表）
--
-- 依据：docs/frontend-revamp/00-plan.md（06 管理中心 → 审计）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，可重复执行。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与其它 foray_* 业务表一致，**不带 tenant_id**，登记在 yudao.tenant.ignore-tables 里。
--
-- 本表是**只追加**的（append-only）：
--       服务层只做 INSERT 与 SELECT，不提供修改接口；逻辑删除列只为对齐 BaseDO 保留。
--       改一条审计记录就等于毁掉它唯一的价值——所以恢复操作（restore）不修改原记录，
--       而是**追加**一条 <原动作>.restore 的新记录，前后两份状态都留痕。
--
-- before_json / after_json 存 bject 的 JSON 快照（列级）：
--       只记录「这次动作改了哪几个字段」，不整行快照——整行快照会把无关字段
--       的变化也记进来，恢复时反而不知道该回滚什么。
--       恢复白名单直接读 before_json 里的同名列，因此**列名必须与目标表列名一致**。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 操作审计 foray_audit_log
--
--    加过 operator_name 这个冗余列：操作人离职后 system_users 行可能被改名，
--    但「当时是谁做的」是历史事实，不该跟着用户表一起变。
--    ip 记 IPv6 也够（VARCHAR(64)），服务层从 ServletUtils.getClientIP() 取。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_audit_log (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    action         VARCHAR(64)  NOT NULL COMMENT '动作标识：<域>.<行为>，如 procurement.leader_approval',
    target_type    VARCHAR(64)  NOT NULL COMMENT '目标类型：采购单 procurement / 任务 task / 偏好 preference ...',
    target_id      BIGINT       NULL DEFAULT NULL COMMENT '目标编号（目标表主键；偏好为 user_id）',
    before_json    TEXT         NULL DEFAULT NULL COMMENT '动作前的列级快照 JSON',
    after_json     TEXT         NULL DEFAULT NULL COMMENT '动作后的列级快照 JSON',
    operator_id    BIGINT       NULL DEFAULT NULL COMMENT '操作人用户编号，对应 system_users.id',
    operator_name  VARCHAR(64)  NULL DEFAULT NULL COMMENT '操作人姓名快照（离职改名后仍保留当时的值）',
    ip             VARCHAR(64)  NULL DEFAULT NULL COMMENT '来源 IP',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_target (target_type, target_id),
    KEY idx_create_time (create_time),
    KEY idx_foray_audit_log_action (action),
    KEY idx_foray_audit_log_operator (operator_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 操作审计日志';