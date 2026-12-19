-- Additive side tables: historical notices have no row, retain their original status.
CREATE TABLE IF NOT EXISTS oa_notice_policy (
 tenant_id BIGINT NOT NULL, notice_id BIGINT NOT NULL, important BOOLEAN NOT NULL DEFAULT FALSE,
 pinned BOOLEAN NOT NULL DEFAULT FALSE, publish_at DATETIME NULL, archived BOOLEAN NOT NULL DEFAULT FALSE,
 archived_by BIGINT, archived_at DATETIME, PRIMARY KEY(tenant_id,notice_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS oa_notice_receipt (
 tenant_id BIGINT NOT NULL, notice_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
 read_time DATETIME NOT NULL, confirm_time DATETIME, PRIMARY KEY(tenant_id,notice_id,user_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS oa_notice_file (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, notice_id BIGINT,
 owner_id BIGINT NOT NULL, name VARCHAR(180) NOT NULL, content MEDIUMBLOB NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, KEY notice_files(tenant_id,notice_id)
) ENGINE=InnoDB;
