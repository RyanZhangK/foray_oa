package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.api.notify.ForayNotifyEventApi;
import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageCategoryEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * OA-18 业务站内信事件箱实现
 *
 * <p>可靠性设计：
 * <ul>
 *     <li>事件在与业务<b>同一个事务</b>里插入，业务回滚事件随之回滚；</li>
 *     <li>事务提交后（afterCommit）立即在独立事务里投递一次；失败不影响已提交的业务；</li>
 *     <li>投递前用条件 UPDATE 抢占（PENDING/FAILED → PROCESSING），并发下只有一方能继续；</li>
 *     <li>站内信落库与事件置 SENT 在同一独立事务：任一失败整体回滚，下次重试时靠
 *     {@code uk_notify_msg_event(tenant_id,event_key,user_id)} 兜底，保证同一收件人只收到一条；</li>
 *     <li>失败按 1/5/15/60 分钟退避重试，累计 5 次进入 DEAD，可人工 replay；僵死 PROCESSING 5 分钟后回收。</li>
 * </ul>
 */
@Service
@Slf4j
public class ForayNotifyEventServiceImpl implements ForayNotifyEventService, ForayNotifyEventApi {

    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_PROCESSING = "PROCESSING";
    static final String STATUS_SENT = "SENT";
    static final String STATUS_FAILED = "FAILED";
    static final String STATUS_DEAD = "DEAD";

    static final int MAX_ATTEMPTS = 5;
    private static final int[] BACKOFF_MINUTES = {1, 5, 15, 60, 120};
    private static final int STALE_PROCESSING_MINUTES = 5;
    private static final int MAX_ERROR_LENGTH = 512;
    private static final int MAX_CONTENT_LENGTH = 1024;
    private static final int REPLAY_LIMIT = 200;

    @Resource
    private JdbcTemplate db;
    @Resource
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate newTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    // ========== 登记 ==========

    @Override
    public Long publishNotifyEvent(ForayNotifyEventCreateReqDTO reqDTO) {
        return publishNotifyEvent(reqDTO, TenantContextHolder.getRequiredTenantId());
    }

    @Override
    public Long publishNotifyEvent(ForayNotifyEventCreateReqDTO reqDTO, Long tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("租户编号不能为空");
        }
        NotifyMessageCategoryEnum category = NotifyMessageCategoryEnum.of(reqDTO.getCategory());
        if (category == null) {
            throw new IllegalArgumentException("消息分类不合法：" + reqDTO.getCategory());
        }
        if (reqDTO.getUserId() == null) {
            throw new IllegalArgumentException("收件人不能为空");
        }
        String[] business = NotifyDeepLinkUtils.sanitizeBusiness(reqDTO.getBusinessType(), reqDTO.getBusinessId());
        String content = truncate(reqDTO.getContent(), MAX_CONTENT_LENGTH);
        LocalDateTime now = LocalDateTime.now();
        Long eventId;
        try {
            db.update("INSERT INTO foray_notify_event (tenant_id, event_key, user_id, user_type, category, business_type,"
                            + " business_id, content, status, attempts, next_retry_at, creator, create_time, updater,"
                            + " update_time, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?)",
                    tenantId, reqDTO.getEventKey(), reqDTO.getUserId(), UserTypeEnum.ADMIN.getValue(), category.getCategory(),
                    business[0], business[1], content, STATUS_PENDING, reqDTO.getNextRetryAt(), "system", now, "system",
                    now, false);
        } catch (DuplicateKeyException ex) {
            // 同一租户 + 事件键 + 收件人已经登记过：保持既有事件及其重试痕迹，不重复投递
            log.info("[publishNotifyEvent][租户({}) 事件键({}) 收件人({}) 已存在，忽略重复登记]",
                    tenantId, reqDTO.getEventKey(), reqDTO.getUserId());
            return null;
        }
        eventId = db.queryForObject("SELECT id FROM foray_notify_event WHERE tenant_id = ? AND event_key = ? AND user_id = ?",
                Long.class, tenantId, reqDTO.getEventKey(), reqDTO.getUserId());
        Long finalEventId = eventId;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        dispatchEvent(finalEventId, tenantId);
                    } catch (Throwable ex) {
                        // 业务事务已提交，投递异常不能再影响业务；事件保持 PENDING，由重试任务兜底
                        log.error("[publishNotifyEvent][事件({}) afterCommit 投递异常]", finalEventId, ex);
                    }
                }
            });
        } else {
            // 无事务上下文（脚本/测试直接调用）：立即投递
            dispatchEvent(eventId, tenantId);
        }
        return eventId;
    }

    // ========== 投递 ==========

    @Override
    public boolean dispatchEvent(Long eventId, Long tenantId) {
        if (eventId == null || tenantId == null) {
            return false;
        }
        try {
            Boolean delivered = newTransaction().execute(status -> deliverInTransaction(eventId, tenantId));
            return Boolean.TRUE.equals(delivered);
        } catch (Throwable ex) {
            log.warn("[dispatchEvent][事件({}) 投递失败，准备记录失败重试]", eventId, ex);
            try {
                newTransaction().executeWithoutResult(status -> markFailedInTransaction(eventId, tenantId, ex));
            } catch (Throwable markEx) {
                log.error("[dispatchEvent][事件({}) 记录失败状态也失败]", eventId, markEx);
            }
            return false;
        }
    }

    /**
     * 独立事务：抢占 → 写站内信 → 置 SENT；任一步失败整个事务回滚
     */
    private Boolean deliverInTransaction(Long eventId, Long tenantId) {
        LocalDateTime now = LocalDateTime.now();
        int claimed = db.update("UPDATE foray_notify_event SET status = ?, update_time = ?"
                        + " WHERE id = ? AND tenant_id = ? AND deleted = false"
                        + " AND status IN (?, ?) AND (next_retry_at IS NULL OR next_retry_at <= ?)",
                STATUS_PROCESSING, now, eventId, tenantId, STATUS_PENDING, STATUS_FAILED, now);
        if (claimed != 1) {
            // 已被其它线程抢占、已发送、已死信或尚未到期
            return Boolean.FALSE;
        }
        List<java.util.Map<String, Object>> rows = db.queryForList(
                "SELECT event_key, user_id, user_type, category, business_type, business_id, content"
                        + " FROM foray_notify_event WHERE id = ? AND tenant_id = ? AND deleted = false",
                eventId, tenantId);
        if (rows.isEmpty()) {
            return Boolean.FALSE;
        }
        java.util.Map<String, Object> row = rows.get(0);
        Long userId = ((Number) row.get("user_id")).longValue();
        Integer userType = row.get("user_type") == null ? UserTypeEnum.ADMIN.getValue()
                : ((Number) row.get("user_type")).intValue();
        try {
            db.update("INSERT INTO system_notify_message (user_id, user_type, template_id, template_code, template_type,"
                            + " template_nickname, template_content, template_params, read_status, creator, create_time,"
                            + " updater, update_time, deleted, tenant_id, category, business_type, business_id, event_key)"
                            + " VALUES (?, ?, 0, 'foray_event', 2, '系统消息', ?, '{}', ?, 'system', ?, 'system', ?, ?, ?, ?, ?, ?, ?)",
                    userId, String.valueOf(userType), row.get("content"), false, now, now, false, tenantId,
                    row.get("category"), row.get("business_type"), row.get("business_id"), row.get("event_key"));
        } catch (DuplicateKeyException ex) {
            // 上一轮已写入站内信但事件状态未来得及置 SENT：唯一键兜底，按已投递处理
            log.info("[deliverInTransaction][事件({}) 对应的站内信已存在，直接置为 SENT]", eventId);
        }
        int sent = db.update("UPDATE foray_notify_event SET status = ?, attempts = attempts + 1, sent_time = ?,"
                        + " next_retry_at = NULL, last_error = NULL, update_time = ?"
                        + " WHERE id = ? AND tenant_id = ? AND status = ?",
                STATUS_SENT, now, now, eventId, tenantId, STATUS_PROCESSING);
        if (sent != 1) {
            throw new IllegalStateException("事件状态已被其它事务修改，eventId=" + eventId);
        }
        return Boolean.TRUE;
    }

    private void markFailedInTransaction(Long eventId, Long tenantId, Throwable ex) {
        List<java.util.Map<String, Object>> rows = db.queryForList(
                "SELECT attempts, status FROM foray_notify_event WHERE id = ? AND tenant_id = ? AND deleted = false",
                eventId, tenantId);
        if (rows.isEmpty()) {
            return;
        }
        int attempts = ((Number) rows.get(0).get("attempts")).intValue() + 1;
        boolean dead = attempts >= MAX_ATTEMPTS;
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextRetryAt = dead ? null : now.plusMinutes(BACKOFF_MINUTES[Math.min(attempts - 1, BACKOFF_MINUTES.length - 1)]);
        String error = truncate(ex.getClass().getSimpleName() + ": " + String.valueOf(ex.getMessage()), MAX_ERROR_LENGTH);
        db.update("UPDATE foray_notify_event SET status = ?, attempts = ?, next_retry_at = ?, last_error = ?, update_time = ?"
                        + " WHERE id = ? AND tenant_id = ? AND deleted = false AND status IN (?, ?)",
                dead ? STATUS_DEAD : STATUS_FAILED, attempts, nextRetryAt, error, now, eventId, tenantId,
                STATUS_PENDING, STATUS_FAILED);
    }

    // ========== 重试 / 重放 ==========

    @Override
    public int dispatchDueEvents(Long tenantId, int limit) {
        if (tenantId == null || limit <= 0) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        // 1. 回收僵死的 PROCESSING（投递过程中进程中断）：视为一次失败，等待下次重试
        db.update("UPDATE foray_notify_event SET status = ?, next_retry_at = ?, last_error = ?, update_time = ?"
                        + " WHERE tenant_id = ? AND deleted = false AND status = ? AND update_time < ?",
                STATUS_FAILED, now, "投递中断，已回收重试", now, tenantId, STATUS_PROCESSING,
                now.minusMinutes(STALE_PROCESSING_MINUTES));
        // 2. 到期事件（PENDING 立即/到点；FAILED 到点）
        List<Long> ids = db.query("SELECT id FROM foray_notify_event WHERE tenant_id = ? AND deleted = false"
                        + " AND status IN (?, ?) AND (next_retry_at IS NULL OR next_retry_at <= ?)"
                        + " ORDER BY id LIMIT ?",
                (rs, rowNum) -> rs.getLong(1), tenantId, STATUS_PENDING, STATUS_FAILED, now, limit);
        int delivered = 0;
        for (Long id : ids) {
            if (dispatchEvent(id, tenantId)) {
                delivered++;
            }
        }
        return delivered;
    }

    @Override
    public int replayEvents(Long tenantId, Collection<Long> ids) {
        if (tenantId == null) {
            throw new IllegalArgumentException("租户编号不能为空");
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> targets = new ArrayList<>();
        if (ids != null && !ids.isEmpty()) {
            for (Long id : ids) {
                if (id == null) {
                    continue;
                }
                int updated = db.update("UPDATE foray_notify_event SET status = ?, attempts = 0, next_retry_at = NULL,"
                                + " last_error = NULL, update_time = ? WHERE id = ? AND tenant_id = ? AND deleted = false"
                                + " AND status IN (?, ?, ?)",
                        STATUS_PENDING, now, id, tenantId, STATUS_PENDING, STATUS_FAILED, STATUS_DEAD);
                if (updated == 1) {
                    targets.add(id);
                }
            }
        } else {
            targets.addAll(db.query("SELECT id FROM foray_notify_event WHERE tenant_id = ? AND deleted = false"
                            + " AND status IN (?, ?) ORDER BY id LIMIT ?",
                    (rs, rowNum) -> rs.getLong(1), tenantId, STATUS_FAILED, STATUS_DEAD, REPLAY_LIMIT));
            for (Long id : targets) {
                db.update("UPDATE foray_notify_event SET status = ?, attempts = 0, next_retry_at = NULL, last_error = NULL,"
                                + " update_time = ? WHERE id = ? AND tenant_id = ? AND deleted = false"
                                + " AND status IN (?, ?)",
                        STATUS_PENDING, now, id, tenantId, STATUS_FAILED, STATUS_DEAD);
            }
        }
        for (Long id : targets) {
            dispatchEvent(id, tenantId);
        }
        return targets.size();
    }

    @Override
    public List<Long> getPendingEventIds(Long tenantId, int limit) {
        return db.query("SELECT id FROM foray_notify_event WHERE tenant_id = ? AND deleted = false"
                        + " AND status IN (?, ?, ?) ORDER BY id LIMIT ?",
                (rs, rowNum) -> rs.getLong(1), tenantId, STATUS_PENDING, STATUS_PROCESSING, STATUS_FAILED, limit);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

}
