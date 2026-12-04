-- ============================================================================
-- 日程提醒的站内信模板种子
--
-- 为什么需要：ForayScheduleReminderJob 只负责「何时发」，真正落库到
-- system_notify_message 的是 system 模块的 NotifySendServiceImpl，它第一步就是
-- validateNotifyTemplate(code) —— 模板不存在直接抛错。
-- 新环境若只导 00-yudao-schema.sql，system_notify_template 是空表，
-- 于是提醒永远发不出去，而且 Job 侧只表现为「发送失败」，不看库根本不知道是缺模板。
--
-- 模板参数与 ForayScheduleReminderJob#templateParams 一一对应：
--   scheduleId / name / startTime / endTime / type / precision
-- type=1 对应 NotifyTemplateTypeEnum.NOTIFICATION_MESSAGE（通知消息，非系统公告）
--
-- params 必须写成 JSON 数组字面量：NotifyTemplateDO.params 是 List<String> + JacksonTypeHandler，
-- 存成 "a,b,c" 逗号分隔字符串会在读模板时抛
--   JsonParseException: Unrecognized token 'a': was expecting (JSON String, Number, Array, Object...)
-- 这是提醒发送失败最常见的原因，且报错在 last_error 里被截断，很容易误判成「通知服务挂了」。
--
-- 可重复执行：用 code 判重，已存在则不覆盖（避免冲掉管理员在前台改过的文案）。
-- ============================================================================

-- 必须显式声明连接字符集：mysql 客户端默认 latin1 会把中文按 latin1 编码写入 utf8mb4 列，
-- 结果是「æ—¥ç¨‹」这种二次编码的乱码，且 CHAR_LENGTH 看起来正常，很难发现。
SET NAMES utf8mb4;

INSERT INTO `system_notify_template`
    (`name`, `code`, `nickname`, `content`, `type`, `params`, `status`, `remark`, `creator`, `updater`)
SELECT '日程提醒', 'foray_schedule_reminder', '系统通知',
       '日程「{name}」即将开始，时间：{startTime} ~ {endTime}',
       1, '["scheduleId","name","startTime","endTime","type","precision"]', 0,
       'Foray 日程模块的到点提醒，参数由 ForayScheduleReminderJob 填入', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_notify_template` WHERE `code` = 'foray_schedule_reminder');

SELECT `id`, `code`, `name`, `type`, `status` FROM `system_notify_template` WHERE `code` = 'foray_schedule_reminder';

-- ============================================================================
-- 修复历史数据：早期版本曾把 params 写成逗号分隔字符串，这里统一纠正为 JSON 数组。
-- 只在 params 不是合法 JSON（不以 '[' 开头）时改写，避免覆盖管理员在后台配好的值。
-- ============================================================================
UPDATE `system_notify_template`
SET `params` = '["scheduleId","name","startTime","endTime","type","precision"]'
WHERE `code` = 'foray_schedule_reminder'
  AND (`params` IS NULL OR `params` NOT LIKE '[%');

SELECT `id`, `code`, `type`, `status`, `params` FROM `system_notify_template` WHERE `code` = 'foray_schedule_reminder';
