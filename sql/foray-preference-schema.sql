-- =====================================================================================
-- Foray OA · 阶段 6「设置」个性化偏好（0 张表 → 1 张表）
--
-- 依据：docs/frontend-revamp/00-plan.md（新 IA 05 设置页「外观与动效」）、
--       docs/frontend-revamp/02-visual.md §4.4（动效偏好只有两态：跟随系统 / 减弱）、
--       docs/frontend-revamp/03-api-contract.md（响应时间序列化口径）。
--
-- 幂等：建表一律 CREATE TABLE IF NOT EXISTS，索引随建表内联，
--       因此本脚本可重复执行且不会报 "Duplicate key name"。
--
-- 公共列（对齐 yudao BaseDO）：creator / create_time / updater / update_time / deleted。
--       与其它 foray_* 业务表一致，**不带 tenant_id**——战队只有一个租户，
--       租户判断由 yudao 侧承担，本表登记在 yudao.tenant.ignore-tables 里。
--
-- 为什么用「一人一行 + UNIQUE(user_id)」而不是键值表：
--       偏好项是固定的几列（主题 / 密度 / 动效 / 工作台布局 / 通知偏好），
--       键值表会让「读一次要查 N 行」，而真正需要弹性扩展的只有布局与通知偏好
--       两项——它们本身就是 JSON/TEXT，塞在一个字段里就够了。
-- =====================================================================================

-- -------------------------------------------------------------------------------------
-- 1. 个性化偏好 foray_user_preference
--
--    三处刻意的设计：
--      1) user_id 上加唯一约束：接口是「部分更新」，没有唯一键就会在并发保存时
--         写出两行，之后读哪一行全看运气。服务层据此可以放心先查后写。
--      2) theme / density / motion 用 VARCHAR 存枚举字面量（dark / comfortable / full），
--         不用 TINYINT 数字编码：前端把这些值直接写进 data-* 属性，
--         存字面量省掉一层「数字 ↔ 字符串」映射，读库即可定位线上问题。
--      3) workbench_layout / notice_prefs 存 JSON 文本而不是拆列：
--         工作台卡片顺序与通知开关都属于「前端自己的结构」，
--         后端只负责原样存取与长度校验，不解析成强类型（解析就意味着以后每加一个开关都要发版）。
-- -------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS foray_user_preference (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '编号',
    user_id           BIGINT       NOT NULL COMMENT '用户编号，对应 system_users.id，一人一条',
    theme             VARCHAR(16)  NOT NULL DEFAULT 'dark' COMMENT '主题：dark / light，缺省 dark',
    density           VARCHAR(16)  NOT NULL DEFAULT 'comfortable' COMMENT '信息密度：comfortable / compact',
    motion            VARCHAR(16)  NOT NULL DEFAULT 'full' COMMENT '动效：full=跟随系统 / reduced=减弱，缺省 full',
    workbench_layout  TEXT         NULL DEFAULT NULL COMMENT '工作台布局 JSON 文本；NULL 表示用默认布局',
    notice_prefs      TEXT         NULL DEFAULT NULL COMMENT '通知偏好 JSON 文本；NULL 表示全部按默认通道',
    creator           VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater           VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted           BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_foray_user_preference_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_bin COMMENT = 'Foray 用户个性化偏好';