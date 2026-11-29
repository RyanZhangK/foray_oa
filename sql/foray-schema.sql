-- =====================================================================================
-- Foray 战队 OA · foray-core 业务表（事项 / 项目 / 日程 / 里程碑）
--
-- 依据：docs/stage0-field-mapping.md 第 2.1 ~ 2.4 节、第 4 节全表清单。
-- 目标库：MySQL 8.0，InnoDB，utf8mb4 / utf8mb4_bin（与 docker-compose.yml 的
--         --collation-server=utf8mb4_bin 一致；用 bin 而不是 general_ci，
--         是因为事项名与项目名里有大量英文缩写，大小写敏感的排序更符合直觉）。
--
-- 幂等：本脚本可重复执行。建表用 CREATE TABLE IF NOT EXISTS，
--       索引随建表语句一起定义（不再单独 CREATE INDEX），因此重复执行不会报
--       "Duplicate key name"。这一点由 tests/test_core_business.py 锁定。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       注意：foray_* 表**不带 tenant_id**。租户隔离由 yudao 侧承担，
--       业务表跨租户共享（战队只有一个租户），详见 application.yaml 的
--       yudao.tenant.ignore-tables。
--
-- 时间精度（plan.md 第 1.2 / 2 / 6.1 节硬约束）：纯日期用 DATE，
--       精确时刻用 DATETIME(3)，**不做日期补零到 00:00**。精度口径另存
--       一个 *_precision 列（1=纯日期，2=精确时刻），判定时据此选边界算法。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 项目 foray_project
--    project 是事项 / 里程碑 / 日程的归属对象，先建它。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_project (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '项目编号',
    name           VARCHAR(100) NOT NULL COMMENT '项目名称（空名迁移为 (未命名) 并进确认清单）',
    description    TEXT         NULL COMMENT '项目说明',
    owner_dept_id  BIGINT       NOT NULL COMMENT '主责组部门编号，对应 system_dept.id',
    plan_start     DATE         NULL COMMENT '计划开始日期（纯日期，不补时刻）',
    plan_end       DATE         NULL COMMENT '计划结束日期（纯日期，不补时刻）',
    status         VARCHAR(16)  NOT NULL DEFAULT '筹备中' COMMENT '项目状态：筹备中/进行中/已结束/已归档',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_project_dept (owner_dept_id),
    KEY idx_foray_project_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 项目';

-- -------------------------------------------------------------------------------------
-- 2. 项目协作组 foray_project_collab
--    旧门户 collab_groups 多选，拆成子表；每个 (project_id, dept_id) 唯一。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_project_collab (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    project_id  BIGINT      NOT NULL COMMENT '项目编号',
    dept_id     BIGINT      NOT NULL COMMENT '协作组部门编号',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_project_collab (project_id, dept_id, deleted),
    KEY idx_foray_project_collab_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 项目协作组';

-- -------------------------------------------------------------------------------------
-- 3. 项目负责人 foray_project_owner
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_project_owner (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    project_id  BIGINT      NOT NULL COMMENT '项目编号',
    user_id     BIGINT      NOT NULL COMMENT '负责人用户编号，对应 system_users.id',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_project_owner (project_id, user_id, deleted),
    KEY idx_foray_project_owner_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 项目负责人';

-- -------------------------------------------------------------------------------------
-- 4. 事项 foray_task（核心表）
--
--    exec_status 与 accept_result 拆开存，理由见 docs/stage0-field-mapping.md 2.2.1：
--    旧门户把「执行到哪」与「验收过没过」压在一个字符串状态里，
--    退回一次就丢失原有执行进度。新库拆成两列后，
--    final_status 作为 STORED 生成列统一回答「这条事项最终算什么状态」，
--    逾期 / 临期 / 数据质量判定都读 final_status，避免各处口径分叉。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_task (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事项编号',
    name           VARCHAR(200) NOT NULL COMMENT '事项名称',
    project_id     BIGINT       NULL COMMENT '主项目编号（仅用于展示；全部关联见 foray_task_extra_project）',
    owner_dept_id  BIGINT       NOT NULL COMMENT '主责组部门编号，多选时首位为主责组',
    priority       VARCHAR(2)   NOT NULL DEFAULT 'P2' COMMENT '优先级：P0/P1/P2/P3',
    exec_status    TINYINT      NOT NULL DEFAULT 0 COMMENT '执行状态：0未开始/1进行中/2受阻/3已完成/4已取消',
    accept_result  TINYINT      NULL DEFAULT NULL COMMENT '验收结果：NULL未提交/1通过/2退回/3取消；只有 1 算完成',
    start_time     DATETIME(3)  NULL COMMENT '开始时间',
    due_time       DATETIME(3)  NULL COMMENT '截止时刻（精确时刻精度时使用）',
    due_date       DATE         NULL COMMENT '截止日期（纯日期精度时使用，不补时刻）',
    due_precision  TINYINT      NOT NULL DEFAULT 2 COMMENT '截止精度：1仅日期/2精确时刻',
    submit_time    DATETIME(3)  NULL COMMENT '提交验收时间',
    done_time      DATETIME(3)  NULL COMMENT '验收通过时间，不得早于 submit_time',
    description    TEXT         NULL COMMENT '事项说明',
    blocker_note   TEXT         NULL COMMENT '阻塞说明，仅 exec_status=2 时有意义',
    final_status   TINYINT GENERATED ALWAYS AS (
        CASE WHEN accept_result = 1 THEN 3
             WHEN accept_result = 3 THEN 4
             ELSE exec_status END
    ) STORED COMMENT '终态（生成列）：验收通过=3已完成/验收取消=4已取消/否则取 exec_status',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_task_project (project_id),
    KEY idx_foray_task_dept (owner_dept_id),
    KEY idx_foray_task_final_status (final_status),
    KEY idx_foray_task_due (due_date, due_time),
    KEY idx_foray_task_submit (submit_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 事项';

-- -------------------------------------------------------------------------------------
-- 5. 事项协作组 foray_task_collab
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_task_collab (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    task_id     BIGINT      NOT NULL COMMENT '事项编号',
    dept_id     BIGINT      NOT NULL COMMENT '协作组部门编号',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_task_collab (task_id, dept_id, deleted),
    KEY idx_foray_task_collab_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 事项协作组';

-- -------------------------------------------------------------------------------------
-- 6. 事项负责人 foray_task_owner
--    允许为空：没有负责人的事项进数据质量页「缺负责人」。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_task_owner (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    task_id     BIGINT      NOT NULL COMMENT '事项编号',
    user_id     BIGINT      NOT NULL COMMENT '负责人用户编号',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_task_owner (task_id, user_id, deleted),
    KEY idx_foray_task_owner_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 事项负责人';

-- -------------------------------------------------------------------------------------
-- 7. 事项多项目关联 foray_task_extra_project
--
--    存**全部**关联项目（含主项目本身）。项目完成率必须按这个集合判定，
--    否则「1/2 完成」会被算成「1/1」（审计 P2-7 / 字段对照表 2.2.4）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_task_extra_project (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    task_id     BIGINT      NOT NULL COMMENT '事项编号',
    project_id  BIGINT      NOT NULL COMMENT '关联项目编号（含主项目）',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_task_extra_project (task_id, project_id, deleted),
    KEY idx_foray_task_extra_project_project (project_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 事项多项目关联';

-- -------------------------------------------------------------------------------------
-- 8. 事项验收日志 foray_task_accept_log
--    验收结论由 Flowable 流程（foray_task_accept）结束后回写 foray_task，
--    本表留痕并记录 process_instance_id，便于「点开日志看流程」与死信排查。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_task_accept_log (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    task_id       BIGINT      NOT NULL COMMENT '事项编号',
    result        TINYINT     NOT NULL COMMENT '结论：1通过/2退回/3取消',
    comment       VARCHAR(500) NULL DEFAULT NULL COMMENT '验收意见',
    operator_id   BIGINT      NOT NULL COMMENT '操作人用户编号',
    operate_time  DATETIME(3) NOT NULL COMMENT '操作时间',
    process_instance_id VARCHAR(64) NULL DEFAULT NULL COMMENT 'Flowable 流程实例编号',
    creator       VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater       VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted       BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_task_accept_log_task (task_id),
    KEY idx_foray_task_accept_log_process (process_instance_id),
    KEY idx_foray_task_accept_log_operator (operator_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 事项验收日志';

-- -------------------------------------------------------------------------------------
-- 9. 里程碑 foray_milestone
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_milestone (
    id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    name           VARCHAR(200) NOT NULL COMMENT '节点名称',
    kind           VARCHAR(16)  NOT NULL DEFAULT '关键检查' COMMENT '节点类型：比赛/关键检查',
    project_id     BIGINT       NULL COMMENT '所属项目编号',
    target_time    DATETIME(3)  NULL COMMENT '目标时刻（精确时刻精度）',
    target_date    DATE         NULL COMMENT '目标日期（纯日期精度，不补时刻）',
    time_precision TINYINT      NOT NULL DEFAULT 2 COMMENT '时间精度：1仅日期/2精确时刻',
    visibility     TINYINT      NOT NULL DEFAULT 1 COMMENT '展示状态：1展示/2隐藏/3已取消',
    description    TEXT         NULL COMMENT '节点说明',
    creator        VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater        VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_milestone_project (project_id),
    KEY idx_foray_milestone_visibility (visibility)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 里程碑';

-- -------------------------------------------------------------------------------------
-- 10. 日程 foray_schedule
--     status 只有 1 正常 / 2 已取消。「待进行/进行中/已结束」是新数据源别名，
--     源端归一为「正常」，由时间派生，不落库（字段对照表 2.4）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_schedule (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    name        VARCHAR(200) NOT NULL COMMENT '日程名称',
    start_time  DATETIME(3)  NOT NULL COMMENT '开始时间',
    end_time    DATETIME(3)  NULL COMMENT '结束时间，可为空（瞬时日程）',
    all_day     BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否全天',
    kind        VARCHAR(16)  NOT NULL DEFAULT '其他' COMMENT '活动类型：例会/联调/测试/训练/检查/比赛/运营活动/其他',
    location    VARCHAR(200) NULL COMMENT '地点',
    project_id  BIGINT       NULL COMMENT '所属项目编号',
    description TEXT         NULL COMMENT '日程说明',
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1正常/2已取消',
    creator     VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_schedule_start (start_time),
    KEY idx_foray_schedule_project (project_id),
    KEY idx_foray_schedule_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 日程';

-- -------------------------------------------------------------------------------------
-- 11. 日程相关组 foray_schedule_group
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_schedule_group (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    schedule_id BIGINT      NOT NULL COMMENT '日程编号',
    dept_id     BIGINT      NOT NULL COMMENT '相关组部门编号',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_schedule_group (schedule_id, dept_id, deleted),
    KEY idx_foray_schedule_group_dept (dept_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 日程相关组';

-- -------------------------------------------------------------------------------------
-- 12. 日程参与人 foray_schedule_participant
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_schedule_participant (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '编号',
    schedule_id BIGINT      NOT NULL COMMENT '日程编号',
    user_id     BIGINT      NOT NULL COMMENT '参与人用户编号',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_schedule_participant (schedule_id, user_id, deleted),
    KEY idx_foray_schedule_participant_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 日程参与人';