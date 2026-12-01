package cn.foray.oa.server.service.notice;

import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishLogRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishReqVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticePublishRespVO;
import cn.foray.oa.server.controller.admin.notice.vo.ForayNoticeRespVO;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

/**
 * 通知（站内信）。
 *
 * <p>本期通道只有站内信：投递即写入 {@code foray_notice_receiver}，写入即视为送达。
 * 飞书/短信没有可用通道，所以不写假状态、不写「待发送」占位行——
 * 那会让发布记录页显示一堆永远不会变成已送达的行。
 */
public interface ForayNoticeService {

    /**
     * 发布通知：解析收件人 → 落通知 → 按人落投递记录（站内信即送达）。
     *
     * @param operatorId 发布人（用于数据范围校验与审计）
     */
    ForayNoticePublishRespVO publish(Long operatorId, ForayNoticePublishReqVO reqVO);

    /**
     * 我的通知分页（不含已撤销）。
     */
    PageResult<ForayNoticeRespVO> getMyPage(Long userId, PageParam pageParam);

    /**
     * 标记已读（幂等）。
     */
    void markRead(Long userId, Long noticeId);

    /**
     * 未读数（不含已撤销）。
     */
    Long getUnreadCount(Long userId);

    /**
     * 发布记录分页（含送达/已读统计与失败原因聚合）。
     */
    PageResult<ForayNoticePublishLogRespVO> getPublishLogs(PageParam pageParam);

}