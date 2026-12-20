package cn.iocoder.yudao.module.system.service.notify;

import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;

import java.util.Collection;
import java.util.List;

/**
 * OA-18 业务站内信事件箱 Service
 *
 * <p>事件与业务写入同事务落库；事务提交后立即投递一次，失败按退避重试，超过次数进入 DEAD 并可人工重放。
 * 同一事件在同一收件人上只投递一次（租户 + 事件键 + 收件人唯一）。
 */
public interface ForayNotifyEventService {

    /**
     * 在调用方事务内登记事件并按需投递
     *
     * @param reqDTO 事件请求
     * @param tenantId 租户编号
     * @return 新事件 id；重复事件返回 null
     */
    Long publishNotifyEvent(ForayNotifyEventCreateReqDTO reqDTO, Long tenantId);

    /**
     * 立即投递一条事件（独立事务）
     */
    boolean dispatchEvent(Long eventId, Long tenantId);

    /**
     * 投递当前租户已到期的事件（含僵死 PROCESSING 回收）
     *
     * @return 本次实际投递成功的事件数
     */
    int dispatchDueEvents(Long tenantId, int limit);

    /**
     * 人工重放：重置失败事件后立即投递
     *
     * @param ids 指定事件 id；为空时重放当前租户全部 FAILED/DEAD 事件
     * @return 重放的事件数
     */
    int replayEvents(Long tenantId, Collection<Long> ids);

    /**
     * 查询当前租户待投递/失败事件数（诊断用）
     */
    List<Long> getPendingEventIds(Long tenantId, int limit);

}
