-- 阶段 5 切流台账：谁已经只读、之前是什么状态
--
-- 为什么要有这张表：plan.md 阶段 5 的出口条件是「无人回旧门户」。
-- 这句话没法靠感觉验证，只能靠「把某人的旧门户切成只读，
-- 然后观察他有没有回来看」——所以得有个地方记下谁被切了、
-- 切之前是什么状态，否则几轮之后没人记得谁本来该是切的。
--
-- 为什么叫 ledger 不叫 status：它不是一个人的属性，
-- 而是一串「某时刻把某人设成什么」的历史。当前状态是表里的最新一行。
-- 每次改动都插新行而不是就地覆盖，就是为了反悔的时候有据可依。

CREATE TABLE IF NOT EXISTS foray_legacy_cutover
(
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id     BIGINT      NOT NULL COMMENT '新系统里的用户编号（system_users.id）',
    cutover     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否已切：1 表示该用户在旧门户只读',
    prev_cutover BIT(1)     NULL COMMENT '上一次的状态；用于反悔时恢复，首条记录为 NULL',
    batch_no    VARCHAR(32) NULL COMMENT '切流批次号，如 rel-1；回退时按它定位',
    note        VARCHAR(200) NULL COMMENT '人写的说明：为什么切／为什么退',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_user (user_id),
    KEY idx_batch (batch_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_bin COMMENT = '阶段 5 切流台账';