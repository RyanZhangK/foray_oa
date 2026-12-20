-- 隔离恢复/迁移演练合成数据（仅用于临时 Compose 项目，禁止用于生产）
-- 覆盖：日程（中文）、采购申请+明细（中文、金额、合计）、考勤周结算（v1/v2 两个版本）
-- 可重复执行：按固定 id 冲突更新，不产生额外行。

SET NAMES utf8mb4;

INSERT INTO `foray_schedule`
(`id`, `type`, `name`, `description`, `project_id`, `start_time`, `end_time`, `all_day`, `precision`, `status`, `priority`,
 `owner_user_id`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES (900001, 2, '发布演练-中文日程', '备份恢复与迁移演练合成数据：中文描述，禁止生产使用', NULL,
        '2026-12-21 09:00:00', '2026-12-21 18:00:00', b'0', 2, 1, 'HIGH', 1, 0, 'drill',
        '2026-12-01 10:00:00', 'drill', '2026-12-01 10:00:00', 0, 1)
ON DUPLICATE KEY UPDATE `name` = VALUES(`name`), `description` = VALUES(`description`);

INSERT INTO `foray_procurement_application`
(`id`, `application_no`, `season`, `category1`, `remark`, `total_amount`, `business_status`, `start_user_id`, `dept_id`,
 `dept_leader_user_id`, `process_instance_id`, `reason`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES (900001, '2027-DRILL-0001', '2027', '标准件', '隔离恢复演练-中文采购事由', 12345.67, 0, 1, NULL, NULL, NULL, NULL,
        'drill', '2026-12-01 10:00:00', 'drill', '2026-12-01 10:00:00', 0, 1)
ON DUPLICATE KEY UPDATE `remark` = VALUES(`remark`), `total_amount` = VALUES(`total_amount`);

INSERT INTO `foray_procurement_item`
(`id`, `application_id`, `material_name`, `spec`, `unit`, `quantity`, `unit_price`, `amount`, `remark`, `sort`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(900001, 900001, '中文物料-深沟球轴承', '6205-2RS 中文规格', '个', 1.0000, 4115.22, 4115.22, '中文备注一', 1, 'drill', '2026-12-01 10:00:00', 'drill', '2026-12-01 10:00:00', 0, 1),
(900002, 900001, '中文物料-同步带', 'HTD-5M 中文规格', '条', 1.0000, 4115.22, 4115.22, '中文备注二', 2, 'drill', '2026-12-01 10:00:00', 'drill', '2026-12-01 10:00:00', 0, 1),
(900003, 900001, '中文物料-接近开关', 'NPN 常开 中文规格', '个', 1.0000, 4115.23, 4115.23, '中文备注三', 3, 'drill', '2026-12-01 10:00:00', 'drill', '2026-12-01 10:00:00', 0, 1)
ON DUPLICATE KEY UPDATE `material_name` = VALUES(`material_name`), `amount` = VALUES(`amount`), `remark` = VALUES(`remark`);

INSERT INTO `foray_attendance_weekly_summary`
(`id`, `user_id`, `week_start_date`, `week_end_date`, `calculation_version`, `rule_id`,
 `required_minutes_per_week`, `base_required_minutes_per_week`, `worked_minutes`, `worked_hours`, `anomaly_minutes`,
 `anomaly_days`, `leave_days`, `on_leave`, `met_required`, `punch_fingerprint`, `settlement_source`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(900001, 1, '2026-12-14', '2026-12-20', 1, 1, 1800, 1800, 2400, 40.0000, 0, 0, 0, b'0', b'1',
 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', 1, 'drill', '2026-12-21 08:00:00', 'drill', '2026-12-21 08:00:00', 0, 1),
(900002, 1, '2026-12-14', '2026-12-20', 2, 1, 1500, 1500, 2400, 40.0000, 60, 1, 1, b'0', b'1',
 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 2, 'drill', '2026-12-21 09:00:00', 'drill', '2026-12-21 09:00:00', 0, 1)
ON DUPLICATE KEY UPDATE `worked_minutes` = VALUES(`worked_minutes`), `worked_hours` = VALUES(`worked_hours`),
                        `anomaly_minutes` = VALUES(`anomaly_minutes`), `punch_fingerprint` = VALUES(`punch_fingerprint`);
