-- Restore an archived ledger on re-upgrade. Stop writers before either direction.
SET @oa11_restore = IF(EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='foray_attendance_request_archive'),
 'RENAME TABLE foray_attendance_request_archive TO foray_attendance_request','SELECT 1');
PREPARE oa11_stmt FROM @oa11_restore;
EXECUTE oa11_stmt;
DEALLOCATE PREPARE oa11_stmt;
CREATE TABLE IF NOT EXISTS foray_attendance_request (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 0, user_id BIGINT NOT NULL,
 request_key VARCHAR(64) COLLATE utf8mb4_bin NOT NULL, original_id BIGINT NULL,
 type VARCHAR(16) NOT NULL, start_time DATETIME NULL, end_time DATETIME NULL,
 punch_id BIGINT NULL, punch_time DATETIME NULL, punch_type TINYINT NULL,
 reason VARCHAR(255) NOT NULL, status VARCHAR(16) NOT NULL, approver_id BIGINT NOT NULL,
 process_instance_id VARCHAR(64) NULL, decision_reason TEXT NULL, decision_user_id BIGINT NULL,
 creator VARCHAR(64), updater VARCHAR(64), create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, deleted TINYINT NOT NULL DEFAULT 0,
 UNIQUE KEY uq_key(tenant_id,user_id,request_key), UNIQUE KEY uq_original(tenant_id,original_id),
 UNIQUE KEY uq_instance(tenant_id,process_instance_id), KEY ix_owner(tenant_id,user_id,status,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS foray_attendance_request_mutex (
 tenant_id BIGINT NOT NULL DEFAULT 0, user_id BIGINT NOT NULL, PRIMARY KEY(tenant_id,user_id)
) ENGINE=InnoDB;
