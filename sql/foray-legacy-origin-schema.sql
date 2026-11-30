-- 阶段 5 前置：给核心业务表补「旧记录来源」列
--
-- 为什么现在补，而不是阶段 4 就补：
--   阶段 4 的迁移把旧飞书记录写进了 foray_project / foray_task / foray_milestone /
--   foray_schedule / foray_procurement，但新旧记录的对应关系只存在 foray_legacy_id_map
--   这张旁表里。旁表能回答「这条旧记录迁成了谁」，却回答不了「这一行业务数据是迁来的
--   还是有人手填的」——而 §7 拍板的是「旧门户保留 2 周只读窗口做差异回查」，
--   差异回查时最常问的一句恰恰就是「这条是飞书里就有的，还是新系统里新填的」。
--
-- 为什么存 legacy_id 而不是只存一个布尔标记：
--   布尔标记只能回答「是不是迁来的」，回答不了「对应飞书里哪一条」。同步挂掉、或者
--   有人怀疑某条数据被改过时，得能顺着这一列直接回到旧记录本身（open_id / record_id
--   在 foray_legacy_id_map 里按 legacy_table + legacy_id 就能查到）。
--
-- 为什么允许 NULL 而不给默认值：
--   NULL 表示「不是迁移来的」这个事实本身有价值——0 或空串会让人以为是「迁移来的但
--   id 是空的」，那是两种完全不同的状况，排查时会误导人。
--
-- 为什么这些列不进 foray_legacy_id_map 的反向索引：
--   反查走的是 legacy_id_map.target_table + target_id，这一列只是业务侧的自证，
--   不参与映射，也不参与幂等判断（幂等仍然只看 uk_table_legacy）。

ALTER TABLE foray_project
    ADD COLUMN legacy_id VARCHAR(64) NULL COMMENT '来源：旧飞书记录编号；NULL 表示新系统内新建',
    ADD KEY idx_project_legacy (legacy_id);

ALTER TABLE foray_task
    ADD COLUMN legacy_id VARCHAR(64) NULL COMMENT '来源：旧飞书记录编号；NULL 表示新系统内新建',
    ADD KEY idx_task_legacy (legacy_id);

ALTER TABLE foray_milestone
    ADD COLUMN legacy_id VARCHAR(64) NULL COMMENT '来源：旧飞书记录编号；NULL 表示新系统内新建',
    ADD KEY idx_milestone_legacy (legacy_id);

ALTER TABLE foray_schedule
    ADD COLUMN legacy_id VARCHAR(64) NULL COMMENT '来源：旧飞书记录编号；NULL 表示新系统内新建',
    ADD KEY idx_schedule_legacy (legacy_id);

ALTER TABLE foray_procurement
    ADD COLUMN legacy_id VARCHAR(64) NULL COMMENT '来源：旧飞书记录编号；NULL 表示新系统内新建',
    ADD KEY idx_procurement_legacy (legacy_id);

-- 值日与考勤周不在这里：
--   值日表 foray_attendance_duty 的旧记录是「某天谁值班」，阶段 4 迁移时只迁了
--   duty_date / weekday 与人员子表，没有可回指的稳定记录编号语义（旧表里同一天
--   可能有多条排序记录，record_id 与业务行是一对多）。给一个对不上的列比不给更糟，
--   所以这张表的来源追溯统一走 foray_legacy_id_map，不重复加列。