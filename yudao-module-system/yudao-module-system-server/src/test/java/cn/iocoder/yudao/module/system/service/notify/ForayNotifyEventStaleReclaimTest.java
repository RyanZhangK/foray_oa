package cn.iocoder.yudao.module.system.service.notify;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 僵死 PROCESSING 回收的真实 SQL 语义（H2 MySQL 模式）：
 * 回收计一次失败并保留重试预算，未到上限仍可重投；达到 5 次进入 DEAD 不再重投。
 */
class ForayNotifyEventStaleReclaimTest {

    private JdbcTemplate db;
    private ForayNotifyEventServiceImpl service;

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:t48-notify-" + System.nanoTime()
                + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        db = new JdbcTemplate(ds);
        db.execute("CREATE TABLE foray_notify_event ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, event_key VARCHAR(255) NOT NULL,"
                + "user_id BIGINT, user_type INT, category VARCHAR(32), business_type VARCHAR(32),"
                + "business_id VARCHAR(64), content VARCHAR(1024), status VARCHAR(32) NOT NULL,"
                + "attempts INT NOT NULL DEFAULT 0, next_retry_at TIMESTAMP NULL, sent_time TIMESTAMP NULL,"
                + "last_error VARCHAR(512), create_time TIMESTAMP NULL, update_time TIMESTAMP NULL,"
                + "deleted BOOLEAN NOT NULL DEFAULT FALSE, UNIQUE (tenant_id, event_key, user_id))");
        db.execute("CREATE TABLE system_notify_message ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT, user_type INT, template_id BIGINT,"
                + "template_code VARCHAR(64), template_type INT, template_nickname VARCHAR(64),"
                + "template_content VARCHAR(1024), template_params VARCHAR(512), read_status BOOLEAN,"
                + "creator VARCHAR(64), create_time TIMESTAMP NULL, updater VARCHAR(64), update_time TIMESTAMP NULL,"
                + "deleted BOOLEAN, tenant_id BIGINT, category VARCHAR(32), business_type VARCHAR(32),"
                + "business_id VARCHAR(64), event_key VARCHAR(255), UNIQUE (tenant_id, event_key, user_id))");
        service = new ForayNotifyEventServiceImpl();
        ReflectionTestUtils.setField(service, "db", db);
        ReflectionTestUtils.setField(service, "transactionManager", new NoopTxManager());
    }

    @Test
    void staleProcessingIsChargedOneAttemptThenStillRetriedWhenDue() {
        LocalDateTime now = LocalDateTime.now();
        insertEvent(1L, "PROCESSING", 0, null, now.minusMinutes(30));

        assertEquals(0, service.dispatchDueEvents(9L, 10), "首次回收后按退避等待，不立即投递");
        Map<String, Object> row = event(1L);
        assertEquals("FAILED", row.get("status"));
        assertEquals(1, ((Number) row.get("attempts")).intValue(), "回收计一次尝试");
        assertEquals("投递中断，已回收重试", row.get("last_error"));
        Timestamp nextRetryAt = (Timestamp) row.get("next_retry_at");
        assertNotNull(nextRetryAt, "未达上限仍保留重试时间");
        assertTrue(nextRetryAt.toLocalDateTime().isAfter(now.plusSeconds(30)), "首次退避为 1 分钟");
        assertEquals(0, countMessages(), "顺延期间不产生通知");

        // 到点后由调度重新投递：仍是同一事件，正常发出且不重复
        db.update("UPDATE foray_notify_event SET next_retry_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), 1L);
        assertEquals(1, service.dispatchDueEvents(9L, 10));
        row = event(1L);
        assertEquals("SENT", row.get("status"));
        assertEquals(2, ((Number) row.get("attempts")).intValue(), "回收一次 + 成功投递一次");
        assertNotNull(row.get("sent_time"));
        assertEquals(1, countMessages());

        db.update("UPDATE foray_notify_event SET next_retry_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), 1L);
        assertEquals(0, service.dispatchDueEvents(9L, 10), "已发送事件不再重投");
        assertEquals(1, countMessages());
    }

    @Test
    void staleProcessingMarksDeadAfterFiveAttemptsAndIsNeverRetried() {
        LocalDateTime now = LocalDateTime.now();
        insertEvent(2L, "PROCESSING", 4, null, now.minusMinutes(30));

        assertEquals(0, service.dispatchDueEvents(9L, 10));
        Map<String, Object> row = event(2L);
        assertEquals("DEAD", row.get("status"), "第 5 次失败进入死信");
        assertEquals(5, ((Number) row.get("attempts")).intValue());
        assertNull(row.get("next_retry_at"));
        assertEquals("投递中断，已回收重试", row.get("last_error"));

        assertEquals(0, service.dispatchDueEvents(9L, 10));
        row = event(2L);
        assertEquals("DEAD", row.get("status"));
        assertEquals(5, ((Number) row.get("attempts")).intValue(), "死信不再增加尝试次数");
        assertEquals(0, countMessages());
    }

    private void insertEvent(long id, String status, int attempts, LocalDateTime nextRetryAt, LocalDateTime updateTime) {
        db.update("INSERT INTO foray_notify_event (id, tenant_id, event_key, user_id, user_type, category,"
                        + " business_type, business_id, content, status, attempts, next_retry_at, sent_time, last_error,"
                        + " create_time, update_time, deleted) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, 9L, "todo:proc-" + id, 7L, 2, "TODO", "PROCESS_INSTANCE", "proc-1", "待办：审批",
                status, attempts, nextRetryAt == null ? null : Timestamp.valueOf(nextRetryAt), null, null,
                Timestamp.valueOf(updateTime), Timestamp.valueOf(updateTime), false);
    }

    private Map<String, Object> event(long id) {
        return db.queryForMap("SELECT status, attempts, next_retry_at, sent_time, last_error"
                + " FROM foray_notify_event WHERE id = ?", id);
    }

    private int countMessages() {
        Integer count = db.queryForObject("SELECT COUNT(*) FROM system_notify_message", Integer.class);
        return count == null ? 0 : count;
    }

    private static class NoopTxManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
