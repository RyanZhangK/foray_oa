-- Stop writes and restore compatible application first. Keep receipts, policies and private files.
-- Never revert to an application ignoring publish_at/archived without hiding restricted rows.
UPDATE system_notice n JOIN oa_notice_policy p ON p.tenant_id=n.tenant_id AND p.notice_id=n.id
 SET n.status=1 WHERE p.archived=1 OR p.publish_at>CONVERT_TZ(UTC_TIMESTAMP(),'+00:00','+08:00');
