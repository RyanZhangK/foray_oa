-- =====================================================================================
-- Foray OA · 阶段 6「管理中心 · 通知」站内信（0 张表 → 2 张表）
--
-- 依据：docs/frontend-revamp/00-plan.md（06 管理中心 → 通知）、
--       docs/frontend-revamp/03-api-contract.md（分页口径 PageParam / PageResult）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，可重复执行。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与其它 foray_* 业务表一致，**不带 tenant_id**，登记在 yudao.tenant.ignore-tables 里。
--
-- 为什么拆成「通知 + 收件人」两张表而不是一条通知带一个收件人列表字段：
--       已读状态、送达状态、失败原因都是**逐人**的；塞进 JSON 字段后
--       「未读数」要扫全表反序列化，收件人一多就退化。拆表后未读数是一条
--       COUNT(*)（user_id + read_time 上有联合索引）。
--
-- 送达口径（本期唯一真实的通道）：
--       站内信一落 foray_notice_receiver 就是「已送达」（delivery_status = 1）——
--       收件人在自己的「我的通知」里立刻能看到。
--       飞书 / 短信本期**没有**接入，接口在响应里用 pendingChannels 明示，
--       绝不写一条 delivery_status = 1 的假记录来冒充「已送达」。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 通知主体 foray_notice
--
--    scope_type 只有两档（1 全队 / 2 按组）：旧门户发通知是「全员 or 勾几个组」，
--    没有「按人点名」的场景——真要点名，发一条按组的再私聊更清楚。
--    scope_dept_ids 存逗号分隔的部门编号（如 "155,158"）：
--    这是**发布时的收件范围快照**，之后部门调整不该改写历史通知的可达范围，
--    所以不建关联子表——子表更适合「还要按组统计」的场景，这里只要回显。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_notice (
    id              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '通知编号',
    title           VARCHAR(200)  NOT NULL COMMENT '标题',
    content         TEXT          NOT NULL COMMENT '正文（纯文本，前端按段落渲染）',
    scope_type      TINYINT       NOT NULL DEFAULT 1 COMMENT '发布范围：1 全队 / 2 按组',
    scope_dept_ids  VARCHAR(500)  NULL DEFAULT NULL COMMENT '按组发布时的部门编号快照，逗号分隔；全队发布为 NULL',
    publisher_id    BIGINT        NULL DEFAULT NULL COMMENT '发布人用户编号，对应 system_users.id',
    publish_time    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '发布时间',
    revoked         BIT(1)        NOT NULL DEFAULT b'0' COMMENT '是否已撤回（本期只留字段，暂未开放撤回接口）',
    creator         VARCHAR(64)   NULL DEFAULT '' COMMENT '创建者',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater         VARCHAR(64)   NULL DEFAULT '' COMMENT '更新者',
    update_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted         BIT(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_notice_publish_time (publish_time),
    KEY idx_foray_notice_publisher (publisher_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 站内通知';

-- -------------------------------------------------------------------------------------
-- 2. 通知收件人 foray_notice_receiver
--
--    (notice_id, user_id) 上加唯一约束：发布时按范围解析收件人，同一个人可能同时
--    命中「全队」与「按组」两条路径，唯一键让「重复投递」在数据库层就被挡掉，
--    服务层不用先查一遍再决定插不插。
--    delivery_status：0 待发送 / 1 已送达 / 2 失败。站内信落库即 1；
--    以后接入飞书时，飞书那一路单独记 0 或 2，站内信这一路仍是 1——
--    两条通道各自成功与否，不能互相覆盖成一个状态。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_notice_receiver (
    id               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '编号',
    notice_id        BIGINT        NOT NULL COMMENT '通知编号',
    user_id          BIGINT        NOT NULL COMMENT '收件人用户编号，对应 system_users.id',
    delivery_status  TINYINT       NOT NULL DEFAULT 0 COMMENT '送达状态：0 待发送 / 1 已送达 / 2 失败',
    fail_reason      VARCHAR(200)  NULL DEFAULT NULL COMMENT '失败原因，仅 delivery_status = 2 时有意义',
    read_time        DATETIME(3)   NULL DEFAULT NULL COMMENT '已读时间；NULL 表示未读',
    creator          VARCHAR(64)   NULL DEFAULT '' COMMENT '创建者',
    create_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater          VARCHAR(64)   NULL DEFAULT '' COMMENT '更新者',
    update_time      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted          BIT(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_notice_receiver (notice_id, user_id),
    KEY idx_foray_notice_receiver_notice (notice_id),
    KEY idx_foray_notice_receiver_user (user_id, read_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 站内通知收件人';