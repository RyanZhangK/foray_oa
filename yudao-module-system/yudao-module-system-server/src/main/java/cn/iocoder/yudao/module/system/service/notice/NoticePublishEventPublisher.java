package cn.iocoder.yudao.module.system.service.notice;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageBusinessTypeEnum;
import cn.iocoder.yudao.module.system.enums.notify.NotifyMessageCategoryEnum;
import cn.iocoder.yudao.module.system.service.notify.ForayNotifyEventService;
import jakarta.annotation.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * OA-18 公告发布事件
 *
 * <p>公告进入发布态（status=0 且未归档）时，为全体在职成员（含发布者本人）登记一条 NOTICE 事件；
 * 同一公告对同一收件人只登记一次（event_key = notice-publish:{noticeId}），重复编辑不会反复打扰。
 * 若设置了未来的 publish_at，事件在 publish_at 之前不会投递，由重试任务到点投递。
 */
@Component
public class NoticePublishEventPublisher {

    static final String EVENT_KEY_PREFIX = "notice-publish:";

    @Resource
    private JdbcTemplate db;
    @Resource
    private ForayNotifyEventService forayNotifyEventService;

    public void publishIfNeeded(Long noticeId, String title, Integer status) {
        if (noticeId == null || !Integer.valueOf(CommonStatusEnum.ENABLE.getStatus()).equals(status)) {
            return;
        }
        Long tenantId = ForayTenantResolver.resolve();
        List<Map<String, Object>> policies = db.queryForList(
                "SELECT archived, publish_at FROM oa_notice_policy WHERE tenant_id = ? AND notice_id = ?", tenantId, noticeId);
        LocalDateTime publishAt = null;
        if (!policies.isEmpty()) {
            Map<String, Object> policy = policies.get(0);
            if (isArchived(policy.get("archived"))) {
                return;
            }
            Object value = policy.get("publish_at");
            if (value instanceof Timestamp) {
                publishAt = ((Timestamp) value).toLocalDateTime();
            } else if (value instanceof LocalDateTime) {
                publishAt = (LocalDateTime) value;
            }
        }
        LocalDateTime nextRetryAt = publishAt != null && publishAt.isAfter(LocalDateTime.now()) ? publishAt : null;
        List<Long> recipients = db.queryForList(
                "SELECT id FROM system_users WHERE tenant_id = ? AND status = ? AND deleted = false ORDER BY id",
                Long.class, tenantId, CommonStatusEnum.ENABLE.getStatus());
        String content = "公告：" + title;
        for (Long userId : recipients) {
            ForayNotifyEventCreateReqDTO reqDTO = new ForayNotifyEventCreateReqDTO();
            reqDTO.setEventKey(EVENT_KEY_PREFIX + noticeId);
            reqDTO.setUserId(userId);
            reqDTO.setCategory(NotifyMessageCategoryEnum.NOTICE.getCategory());
            reqDTO.setBusinessType(NotifyMessageBusinessTypeEnum.NOTICE.getType());
            reqDTO.setBusinessId(String.valueOf(noticeId));
            reqDTO.setContent(content);
            reqDTO.setNextRetryAt(nextRetryAt);
            forayNotifyEventService.publishNotifyEvent(reqDTO, tenantId);
        }
    }

    private static boolean isArchived(Object archived) {
        if (archived instanceof Boolean) {
            return (Boolean) archived;
        }
        return archived instanceof Number && ((Number) archived).intValue() != 0;
    }

}
