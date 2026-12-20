-- Stop writers and finish pending processes first. Preserve the ledger and all approved facts.
SET @oa11_archive = IF(EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='foray_attendance_request'),
 'RENAME TABLE foray_attendance_request TO foray_attendance_request_archive','SELECT 1');
PREPARE oa11_stmt FROM @oa11_archive;
EXECUTE oa11_stmt;
DEALLOCATE PREPARE oa11_stmt;
DROP TABLE IF EXISTS foray_attendance_request_mutex;
