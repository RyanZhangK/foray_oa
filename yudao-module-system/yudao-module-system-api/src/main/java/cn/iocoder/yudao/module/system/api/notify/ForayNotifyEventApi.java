package cn.iocoder.yudao.module.system.api.notify;

import cn.iocoder.yudao.module.system.api.notify.dto.ForayNotifyEventCreateReqDTO;
import jakarta.validation.Valid;

/**
 * OA-18 业务事件箱 API（单体进程内本地调用，非 Feign）
 *
 * <p>为什么不用 {@code @FeignClient}：事件必须与业务写入处于同一个数据库事务，
 * 否则业务回滚后事件仍会落库并投递。单体部署下业务模块直接注入本接口的本地实现。
 */
public interface ForayNotifyEventApi {

    /**
     * 在调用方事务内登记一条待投递站内信事件（按 租户+事件键+收件人 幂等）
     *
     * @param reqDTO 事件内容
     * @return 新登记的事件编号；重复事件返回 null（不覆盖已存在事件的状态与重试痕迹）
     */
    Long publishNotifyEvent(@Valid ForayNotifyEventCreateReqDTO reqDTO);

    /**
     * 在调用方事务内登记一条待投递站内信事件，并显式指定归属租户。
     *
     * <p>流程事件等没有 HTTP 会话的后台路径必须使用本方法：租户由调用方按
     * 流程实例/任务等实体租户传入，不能依赖线程上下文。</p>
     *
     * @param reqDTO 事件内容
     * @param tenantId 事件所属租户编号
     * @return 新登记的事件编号；重复事件返回 null（不覆盖已存在事件的状态与重试痕迹）
     */
    Long publishNotifyEvent(@Valid ForayNotifyEventCreateReqDTO reqDTO, Long tenantId);

}
