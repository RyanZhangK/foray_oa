SET NAMES utf8mb4;

-- ============================================================================
-- 单租户部署收尾：清理演示租户的冗余账号
--
-- 背景：yudao 基础库 ruoyi-vue-pro.sql 自带若干演示租户（118/119/120/121/122/165），
-- 每个租户里都有一个账号，其中 tenant_id=121 的租户里同样有一个 username='test'。
--
-- Foray 采用 yudao.tenant.enable=false（单组织部署），租户拦截器关闭后，
-- SystemUserServiceImpl#getUserByUsername 不再按 tenant_id 过滤，会 selectOne 到两行
-- username='test'，抛 TooManyResultsException: Expected one result (or null) to be returned
-- by selectOne(), but found: 2，表现为「登录接口 500 系统异常」。
--
-- 因此单租户部署时必须保证 system_users 里 username 全局唯一。本脚本把
-- tenant_id <> 1 的演示账号逻辑删除（不物理删除，保留可追溯性）。
--
-- 平台运营所需的「跨租户切换」功能在单组织部署下不会用到，删掉这些账号无副作用。
-- 若将来重新启用多租户，从备份恢复即可。
--
-- 执行时机：导入 00-yudao-schema.sql 之后、开通任何账号之前。
-- 可重复执行。
-- ============================================================================

UPDATE `system_users`
SET `deleted` = 1,
    `update_time` = CURRENT_TIMESTAMP
WHERE `tenant_id` <> 1
  AND `deleted` = 0;

-- 校验：执行后应返回 0 行（存在重名账号说明还有别处需要处理）
-- SELECT username, COUNT(*) AS c
-- FROM system_users
-- WHERE deleted = 0
-- GROUP BY username
-- HAVING c > 1;