-- =====================================================================================
-- Foray 战队 OA · 考勤与值日表（foray-module-attendance）
--
-- 依据：docs/stage0-field-mapping.md 第 2.5.2 节（考勤结算 → foray_attendance_week +
--       明细）、2.5.3 节（考勤计算规则）、2.7 节（duty → foray_duty），
--       以及 plan.md 第 2 节业务规则与第 6.3 节技术设计。
-- 目标库：MySQL 8.0，InnoDB，utf8mb4 / utf8mb4_bin（与 foray-schema.sql 一致）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，
--       本脚本可重复执行且不会报 "Duplicate key name"（由 tests/test_attendance_api.py 锁定）。
--
-- 与既有脚本的关系：本文件只负责考勤域，独立于 foray-schema.sql / foray-procurement-schema.sql，
--       三个文件都能在空库上直接跑，顺序先后不影响结果。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与核心业务表一致，**不带 tenant_id**——战队只有一个租户，
--       考勤四张表都在 application.yaml 的 yudao.tenant.ignore-tables 里。
--
-- 时间精度（plan.md 第 1.2 / 2 / 6.1 节硬约束）：纯日期用 DATE，精确时刻用 DATETIME(3)。
--       考勤周起点 week_start 存的是**北京时间周一那一天**（DATE），不存 00:00 时刻，
--       避免「有人把时区写成 UTC 之后周一变成周日」这类经典事故。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 打卡会话 foray_attendance_punch（旧 foray_attendance_session）
--
--    为什么是「会话」而不是「每天一条」：一人一天可以打两段卡（上午、晚上加练），
--    旧门户也允许。时长不落在这一列上——它由纯函数按签到签退现算并按日期分界切分，
--    所以这张表只存事实（两个时刻），不存结论。
--
--    未闭合：check_out_at 为 NULL 表示「签了到还没签退」。严格口径下这段不计时长
--    （用户拍板：必须有完整签到签退才计时长，不允许手工补时长）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_attendance_punch (
    id           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '打卡编号',
    user_id      BIGINT      NOT NULL COMMENT '用户编号，对应 system_users.id',
    check_in_at  DATETIME(3) NOT NULL COMMENT '签到时刻（Asia/Shanghai 墙上时间）',
    check_out_at DATETIME(3) NULL DEFAULT NULL COMMENT '签退时刻；NULL 表示未闭合',
    remark       VARCHAR(200) NULL DEFAULT NULL COMMENT '备注：补签说明、异常原因等',
    creator      VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater      VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_attendance_punch_user_in (user_id, check_in_at),
    KEY idx_foray_attendance_punch_in (check_in_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 考勤打卡会话';

-- -------------------------------------------------------------------------------------
-- 2. 周汇总 foray_attendance_week
--
--    (user_id, week_start) 唯一键是周结算 Job 幂等的**兜底**：Job 只写绝对值
--    （hours = 重算结果），不做 total = total + delta，重复触发只会把同一个答案再写一次；
--    真出现并发插入时，唯一键让第二条插入失败而不是产生两行账。
--
--    hours 与 week_base 的关系沿用旧门户：页面上显示的「本周时长」= hours - week_base。
--    week_base 是换周时的周初快照，用来区分「新的一周从 0 开始」与「整周绝对值」。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_attendance_week (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '周汇总编号',
    user_id         BIGINT       NOT NULL COMMENT '用户编号，对应 system_users.id',
    week_start      DATE         NOT NULL COMMENT '考勤周起点：北京时间周一（DATE，不是时刻）',
    hours           DECIMAL(10,4) NOT NULL DEFAULT 0.0000 COMMENT '本周绝对值时长，服务端重算写入',
    week_base       DECIMAL(10,4) NOT NULL DEFAULT 0.0000 COMMENT '周初时长快照',
    last_week_hours DECIMAL(10,4) NOT NULL DEFAULT 0.0000 COMMENT '上周时长，结算后写入',
    ok              BIT(1)       NOT NULL DEFAULT b'0' COMMENT '本周是否达标：严格大于 30 小时',
    last_week_ok    BIT(1)       NOT NULL DEFAULT b'0' COMMENT '上周是否达标',
    on_leave        BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否整周请假：不参与达标判定',
    leave_reason    VARCHAR(200) NULL DEFAULT NULL COMMENT '整周请假原因',
    anomaly_count   INT          NOT NULL DEFAULT 0 COMMENT '异常天数：缺签退等的日期数',
    creator         VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater         VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted         BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_attendance_week_user_start (user_id, week_start),
    KEY idx_foray_attendance_week_start (week_start)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 考勤周汇总';

-- -------------------------------------------------------------------------------------
-- 3. 请假 foray_attendance_leave（按天）
--
--    按天存而不是按区间存：plan.md 允许「整周请假」「周三下午请假」并存，
--    按天存之后，判断整周请假只需要数 7 天有没有填满，不需要在区间上做减法。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_attendance_leave (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '请假编号',
    user_id     BIGINT       NOT NULL COMMENT '用户编号，对应 system_users.id',
    leave_date  DATE         NOT NULL COMMENT '请假日期（纯日期）',
    kind        TINYINT      NOT NULL DEFAULT 1 COMMENT '请假类型：1 事假 / 2 病假 / 3 公出 / 4 其他',
    reason      VARCHAR(200) NULL DEFAULT NULL COMMENT '请假原因',
    creator     VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_attendance_leave_user_date (user_id, leave_date),
    KEY idx_foray_attendance_leave_date (leave_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 请假（按天）';

-- -------------------------------------------------------------------------------------
-- 4. 值日登记 foray_attendance_duty（旧 foray_duty）
--
--    两种登记方式（docs/stage0-field-mapping.md 2.7）：duty_date 与 weekday 二选一，
--    用 CHECK 约束把它钉在库里——服务层校验会漏（导入脚本、手写 SQL 都能绕过），
--    而这条约束不会。查询时的优先级（按日期行覆盖按星期行）在服务层实现。
--    sort 用于同日多人排班的展示顺序。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_attendance_duty (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '值日登记编号',
    duty_date   DATE         NULL DEFAULT NULL COMMENT '按具体日期登记；与 weekday 二选一',
    weekday     TINYINT      NULL DEFAULT NULL COMMENT '按星期登记：1=周一 … 7=周日；与 duty_date 二选一',
    sort        INT          NOT NULL DEFAULT 0 COMMENT '同日多人排班的展示顺序',
    remark      VARCHAR(200) NULL DEFAULT NULL COMMENT '说明：例如「加练日调整」',
    creator     VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_attendance_duty_date (duty_date),
    KEY idx_foray_attendance_duty_weekday (weekday),
    CONSTRAINT chk_foray_attendance_duty_mode
        CHECK ((duty_date IS NOT NULL AND weekday IS NULL) OR (duty_date IS NULL AND weekday IS NOT NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 值日登记（按日期或按星期）';

-- -------------------------------------------------------------------------------------
-- 5. 值日人员 foray_attendance_duty_person（旧 foray_duty_person 子表）
--
--    一人一行：同一登记可以排多人，展示按 sort、再按 id。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_attendance_duty_person (
    id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '值日人员编号',
    duty_id     BIGINT      NOT NULL COMMENT '值日登记编号，对应 foray_attendance_duty.id',
    user_id     BIGINT      NOT NULL COMMENT '用户编号，对应 system_users.id',
    sort        INT         NOT NULL DEFAULT 0 COMMENT '同组内展示顺序',
    creator     VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater     VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
    update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted     BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    KEY idx_foray_attendance_duty_person_duty (duty_id, sort),
    KEY idx_foray_attendance_duty_person_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 值日人员';