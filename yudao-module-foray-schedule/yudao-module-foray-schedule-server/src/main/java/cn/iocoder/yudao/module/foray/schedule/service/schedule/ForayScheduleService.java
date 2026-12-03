package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleCreateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForaySchedulePageReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleParticipantUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleTimeUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.controller.admin.schedule.vo.ForayScheduleUpdateReqVO;
import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import jakarta.validation.Valid;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 日程 Service。
 *
 * <p>约定：所有<b>写</b>方法都由服务层自己做资源级鉴权（{@link ForaySchedulePermissionService}），
 * Controller 上的 {@code @PreAuthorize} 只管「有没有这个功能权限」，两者缺一不可。
 *
 * @author foray
 */
public interface ForayScheduleService {

    Long createSchedule(@Valid ForayScheduleCreateReqVO createReqVO);

    void updateSchedule(@Valid ForayScheduleUpdateReqVO updateReqVO);

    /**
     * 单独调整时间：会作废旧提醒并按新时间重建（同一事务、对主行加锁）。
     */
    void updateScheduleTime(@Valid ForayScheduleTimeUpdateReqVO updateReqVO);

    void updateParticipants(@Valid ForayScheduleParticipantUpdateReqVO updateReqVO);

    void cancelSchedule(Long id, String reason);

    void deleteSchedule(Long id);

    /**
     * 取详情；无读权限直接抛权限异常（不返回「不存在」以免泄露编号有效性）。
     */
    ForayScheduleDO getSchedule(Long id);

    /**
     * 批量取详情（RPC 用，不做用户鉴权，调用方在服务内部）。
     */
    List<ForayScheduleDO> getScheduleList(Collection<Long> ids);

    PageResult<ForayScheduleDO> getSchedulePage(@Valid ForaySchedulePageReqVO pageReqVO);

    /**
     * 按用户 + 时间窗取有效日程（重叠语义）。
     *
     * <p>{@code userId} 允许指定他人，但返回结果会按当前登录用户的可读范围过滤：
     * 管理员全量可见，其他人只保留自己可读（负责人 / 参与人）的日程。
     * 调用方无需（也不应）再做一次过滤。
     */
    List<ForayScheduleDO> getScheduleListByUserAndTimeRange(Long userId, LocalDateTime rangeStart,
                                                            LocalDateTime rangeEnd);

    /**
     * 按时间窗取全部有效日程（重叠语义）。
     */
    List<ForayScheduleDO> getScheduleListByTimeRange(LocalDateTime rangeStart, LocalDateTime rangeEnd);

}