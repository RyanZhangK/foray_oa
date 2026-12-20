package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OA-18 事件箱：重复登记忽略、事务提交后投递、失败退避/死信、僵死回收、重放与多收件人去重
 */
class ForayNotifyEventServiceImplTest {

    private FakeDb db;
    private ForayNotifyEventServiceImpl service;

    @BeforeEach
    void setUp() {
        db = new FakeDb();
        service = new ForayNotifyEventServiceImpl();
        ReflectionTestUtils.setField(service, "db", db);
        ReflectionTestUtils.setField(service, "transactionManager", new NoopTxManager());
    }

    @Test
    void invalidCategoryIsRejected() {
        ForayNotifyEventCreateReqDTO req = request("notice-publish:5");
        req.setCategory("BOGUS");
        assertThrows(IllegalArgumentException.class, () -> service.publishNotifyEvent(req, 9L));
        assertTrue(db.updates.isEmpty());
    }

    @Test
    void duplicatePublishIsIgnoredWithoutSecondDelivery() {
        db.onUpdate = sql -> {
            if (sql.startsWith("INSERT INTO foray_notify_event")) {
                throw new DuplicateKeyException("uk_notify_event");
            }
            return 1;
        };
        assertNull(service.publishNotifyEvent(request("notice-publish:5"), 9L));
        assertEquals(0, db.queryForObjectCalls, "重复登记不应再去查事件 id");
        assertTrue(db.countUpdates("INSERT INTO system_notify_message") == 0, "重复登记不应再投递站内信");
    }

    @Test
    void publishDeliversAfterCommitAndSanitizesContentAndBusiness() {
        db.eventId = 42L;
        db.onQueryForList = sql -> List.of(eventRow("NOTICE", "NOTICE", "5", "公告：测试"));
        ForayNotifyEventCreateReqDTO req = request("notice-publish:5");
        req.setCategory("NOTICE");
        req.setBusinessType("REQUEST");
        req.setBusinessId("bad-id"); // REQUEST 只接受正整数编号，非法深链写事件时置空
        req.setContent("x".repeat(1100));

        Long eventId = service.publishNotifyEvent(req, 9L);

        assertEquals(42L, eventId);
        Object[] eventArgs = db.argsOf("INSERT INTO foray_notify_event");
        assertEquals(9L, eventArgs[0]);
        assertEquals("notice-publish:5", eventArgs[1]);
        assertEquals(7L, eventArgs[2]);
        assertEquals("NOTICE", eventArgs[4]);
        assertNull(eventArgs[5], "非法深链类型/编号写事件时置空");
        assertNull(eventArgs[6]);
        assertEquals(1024, ((String) eventArgs[7]).length(), "超长正文截断到 1024");
        assertEquals("PENDING", eventArgs[8]);

        assertEquals(1, db.countUpdates("INSERT INTO system_notify_message"), "立即投递一次站内信");
        Object[] msgArgs = db.argsOf("INSERT INTO system_notify_message");
        assertEquals(7L, msgArgs[0]);
        assertEquals("NOTICE", msgArgs[8]);
        assertEquals("NOTICE", msgArgs[9]);
        assertEquals("5", msgArgs[10]);
        assertEquals("notice-publish:5", msgArgs[11]);
        Object[] sentArgs = db.argsOf("sent_time = ?");
        assertEquals("SENT", sentArgs[0]);
    }

    @Test
    void multiRecipientEventWritesOneMessagePerRecipient() {
        db.eventId = 43L;
        db.onQueryForList = sql -> List.of(eventRow("NOTICE", "NOTICE", "5", "公告：测试"));
        publishNotifyEventForRecipient("notice-publish:5", 7L, 9L);
        publishNotifyEventForRecipient("notice-publish:5", 8L, 9L);

        assertEquals(2, db.countUpdates("INSERT INTO foray_notify_event"), "每个收件人各登记一条事件");
        assertEquals(2, db.countUpdates("INSERT INTO system_notify_message"), "每个收件人各收到一条站内信");
        // 事件键保持业务键本身，唯一性靠 (tenant_id, event_key, user_id)，多收件人互不冲突
        List<Object[]> msgArgs = db.argsOfAll("INSERT INTO system_notify_message");
        assertEquals("notice-publish:5", msgArgs.get(0)[11]);
        assertEquals("notice-publish:5", msgArgs.get(1)[11]);
    }

    @Test
    void deliveryFailureBacksOffThenDeadAfterFiveAttempts() {
        db.onQueryForList = sql -> sql.contains("SELECT attempts")
                ? List.of(Map.of("attempts", 0, "status", "PENDING"))
                : List.of(eventRow("TODO", "PROCESS_INSTANCE", "proc-1", "待办：审批"));
        db.onUpdate = sql -> {
            if (sql.startsWith("INSERT INTO system_notify_message")) {
                throw new RuntimeException("db down");
            }
            return 1;
        };
        assertFalse(service.dispatchEvent(42L, 9L));
        Object[] failedArgs = db.argsOf("last_error = ?, update_time = ?");
        assertEquals("FAILED", failedArgs[0]);
        assertEquals(1, failedArgs[1]);
        assertNotNull(failedArgs[2], "首次失败按退避时间等待重试");
        assertTrue(((String) failedArgs[3]).startsWith("RuntimeException"), "失败痕迹记录异常类型与原因");

        db.resetUpdates();
        db.onQueryForList = sql -> sql.contains("SELECT attempts")
                ? List.of(Map.of("attempts", 4, "status", "FAILED"))
                : List.of(eventRow("TODO", "PROCESS_INSTANCE", "proc-1", "待办：审批"));
        assertFalse(service.dispatchEvent(42L, 9L));
        Object[] deadArgs = db.argsOf("last_error = ?, update_time = ?");
        assertEquals("DEAD", deadArgs[0], "累计 5 次失败进入死信");
        assertEquals(5, deadArgs[1]);
        assertNull(deadArgs[2], "死信不再自动重试");
    }

    @Test
    void duplicateMessageInsertStillMarksEventSent() {
        db.onQueryForList = sql -> List.of(eventRow("REMINDER", "PROCESS_INSTANCE", "proc-1", "流程已通过：采购"));
        db.onUpdate = sql -> {
            if (sql.startsWith("INSERT INTO system_notify_message")) {
                throw new DuplicateKeyException("uk_notify_msg_event");
            }
            return 1;
        };
        assertTrue(service.dispatchEvent(42L, 9L), "上一轮已写入站内信时按已投递处理");
        assertEquals("SENT", db.argsOf("sent_time = ?")[0]);
    }

    @Test
    void claimLoseDoesNotDeliverTwice() {
        db.onQueryForList = sql -> List.of(eventRow("TODO", "PROCESS_INSTANCE", "proc-1", "待办：审批"));
        db.onUpdate = sql -> sql.contains("next_retry_at <= ?") ? 0 : 1;
        assertFalse(service.dispatchEvent(42L, 9L), "抢占失败（已被其它线程投递或未到期）不投递");
        assertEquals(0, db.countUpdates("INSERT INTO system_notify_message"));
        assertTrue(db.updates.stream().noneMatch(sql -> sql.contains("last_error = ?")));
    }

    @Test
    void dueEventsReclaimsStaleProcessingAndDelivers() {
        db.ids = List.of(11L, 12L);
        db.onQueryForList = sql -> List.of(eventRow("TODO", "PROCESS_INSTANCE", "proc-1", "待办：审批"));
        assertEquals(2, service.dispatchDueEvents(9L, 10));
        assertEquals(2, db.countUpdates("INSERT INTO system_notify_message"));
        assertTrue(db.updates.get(0).contains("AND status = ? AND update_time < ?"), "先回收超时 PROCESSING");
        Object[] staleArgs = db.updateArgs.get(0);
        assertTrue(db.updates.get(0).contains("attempts = attempts + 1"), "回收也计入有限尝试预算");
        assertEquals(5, staleArgs[0], "回收后达 5 次上限");
        assertEquals("DEAD", staleArgs[1], "达到上限进入死信");
        assertEquals("FAILED", staleArgs[2], "未达上限仍可重试");
        assertEquals(5, staleArgs[3]);
        assertEquals("投递中断，已回收重试", staleArgs[9]);
        assertEquals(9L, staleArgs[11]);
        assertEquals("PROCESSING", staleArgs[12]);
        assertNotNull(staleArgs[13], "只回收超时未更新的进程");
        assertTrue(db.updates.get(1).contains("next_retry_at <= ?"), "再取到期事件投递");
        assertEquals(0, service.dispatchDueEvents(9L, 0), "limit 非法不发");
    }

    @Test
    void archivedNoticeEventIsCancelledBeforeClaimAndNeverDelivered() {
        db.onQueryForList = sql -> List.of(eventRow("NOTICE", "NOTICE", "5", "公告：测试"));
        db.policyRows = List.of(Map.of("archived", true));
        assertFalse(service.dispatchEvent(43L, 9L));
        assertEquals(0, db.countUpdates("INSERT INTO system_notify_message"), "归档后不再产生新通知");
        assertTrue(db.updates.stream().noneMatch(sql -> sql.contains("SET status = ?, update_time = ?")),
                "取消事件前不抢占投递");
        Object[] cancelArgs = db.argsOf("SET status = ?, next_retry_at = NULL, last_error = ?");
        assertEquals("DEAD", cancelArgs[0]);
        assertEquals("公告已归档，取消投递", cancelArgs[1]);
        assertEquals(43L, cancelArgs[3]);
        assertEquals(9L, cancelArgs[4]);
    }

    @Test
    void disabledOrDeletedNoticeEventIsCancelledBeforeClaim() {
        db.onQueryForList = sql -> List.of(eventRow("NOTICE", "NOTICE", "5", "公告：测试"));
        db.noticeRows = List.of(Map.of("status", 1));
        assertFalse(service.dispatchEvent(44L, 9L));
        assertEquals(0, db.countUpdates("INSERT INTO system_notify_message"));
        Object[] cancelArgs = db.argsOf("SET status = ?, next_retry_at = NULL, last_error = ?");
        assertEquals("DEAD", cancelArgs[0]);
        assertEquals("公告不可见或已删除，取消投递", cancelArgs[1]);

        db.resetUpdates();
        db.noticeRows = List.of();
        assertFalse(service.dispatchEvent(44L, 9L));
        assertEquals(0, db.countUpdates("INSERT INTO system_notify_message"));
        assertEquals("公告不可见或已删除，取消投递",
                db.argsOf("SET status = ?, next_retry_at = NULL, last_error = ?")[1]);
    }

    @Test
    void futurePublishAtReschedulesEventInsteadOfDeliveringEarly() {
        LocalDateTime publishAt = LocalDateTime.now().plusMinutes(10);
        db.onQueryForList = sql -> List.of(eventRow("NOTICE", "NOTICE", "5", "公告：测试"));
        db.policyRows = List.of(Map.of("archived", false, "publish_at", publishAt));
        assertFalse(service.dispatchEvent(45L, 9L));
        assertEquals(0, db.countUpdates("INSERT INTO system_notify_message"), "未到定时不投递");
        Object[] deferArgs = db.argsOf("SET next_retry_at = ?, update_time = ?");
        assertEquals(publishAt, deferArgs[0]);
        assertEquals(45L, deferArgs[2]);
        assertEquals(9L, deferArgs[3]);
        assertTrue(db.updates.stream().noneMatch(sql -> sql.contains("SET status = ?, update_time = ?")),
                "顺延不抢占事件");
    }

    @Test
    void replayResetsOnlyReplayableEventsAndDispatches() {
        db.onQueryForList = sql -> List.of(eventRow("REMINDER", "PROCESS_INSTANCE", "proc-1", "流程已驳回：采购"));
        db.onUpdate = sql -> {
            if (sql.contains("attempts = 0")) {
                Object[] args = db.updateArgs.get(db.updateArgs.size() - 1);
                return Long.valueOf(7L).equals(args[2]) ? 1 : 0;
            }
            return 1;
        };
        assertEquals(1, service.replayEvents(9L, List.of(7L, 8L)));
        assertEquals(2, db.countUpdates("attempts = 0"), "两条都尝试重置，只有可重放的那条生效");
        assertEquals(1, db.countUpdates("INSERT INTO system_notify_message"));
    }

    private ForayNotifyEventCreateReqDTO request(String eventKey) {
        ForayNotifyEventCreateReqDTO req = new ForayNotifyEventCreateReqDTO();
        req.setEventKey(eventKey);
        req.setUserId(7L);
        req.setCategory("NOTICE");
        req.setBusinessType("NOTICE");
        req.setBusinessId("5");
        req.setContent("公告：测试");
        return req;
    }

    private static Map<String, Object> eventRow(String category, String businessType, String businessId, String content) {
        Map<String, Object> row = new HashMap<>();
        row.put("event_key", "notice-publish:5");
        row.put("user_id", 7L);
        row.put("user_type", 2);
        row.put("category", category);
        row.put("business_type", businessType);
        row.put("business_id", businessId);
        row.put("content", content);
        return row;
    }

    /** 直接以指定收件人登记并投递，模拟公告给多个收件人各发一条事件 */
    private void publishNotifyEventForRecipient(String eventKey, Long userId, Long tenantId) {
        ForayNotifyEventCreateReqDTO req = request(eventKey);
        req.setUserId(userId);
        service.publishNotifyEvent(req, tenantId);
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

    private static class FakeDb extends JdbcTemplate {
        final List<String> updates = new ArrayList<>();
        final List<Object[]> updateArgs = new ArrayList<>();
        Function<String, Integer> onUpdate = sql -> 1;
        Function<String, List<Map<String, Object>>> onQueryForList = sql -> List.of();
        List<Map<String, Object>> noticeRows = List.of(Map.of("status", 0));
        List<Map<String, Object>> policyRows = List.of(Map.of("archived", false));
        Long eventId = 42L;
        List<Long> ids = List.of();
        int queryForObjectCalls;

        @Override
        public int update(String sql, Object... args) {
            updates.add(sql);
            updateArgs.add(args);
            return onUpdate.apply(sql);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            queryForObjectCalls++;
            return requiredType.cast(eventId);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            if (sql.contains("FROM system_notice")) {
                return noticeRows;
            }
            if (sql.contains("FROM oa_notice_policy")) {
                return policyRows;
            }
            return onQueryForList.apply(sql);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            return (List<T>) ids;
        }

        int countUpdates(String fragment) {
            return (int) updates.stream().filter(sql -> sql.contains(fragment)).count();
        }

        Object[] argsOf(String fragment) {
            for (int i = 0; i < updates.size(); i++) {
                if (updates.get(i).contains(fragment)) {
                    return updateArgs.get(i);
                }
            }
            throw new AssertionError("没有执行包含 [" + fragment + "] 的 SQL");
        }

        List<Object[]> argsOfAll(String fragment) {
            List<Object[]> result = new ArrayList<>();
            for (int i = 0; i < updates.size(); i++) {
                if (updates.get(i).contains(fragment)) {
                    result.add(updateArgs.get(i));
                }
            }
            return result;
        }

        void resetUpdates() {
            updates.clear();
            updateArgs.clear();
        }
    }

}
