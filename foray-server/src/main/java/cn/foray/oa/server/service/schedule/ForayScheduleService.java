package cn.foray.oa.server.service.schedule;

import cn.foray.oa.server.controller.admin.core.vo.ForaySchedulePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayScheduleSaveReqVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Foray 日程 Service。
 */
public interface ForayScheduleService {

    Long createSchedule(ForayScheduleSaveReqVO reqVO, Long userId);

    void updateSchedule(ForayScheduleSaveReqVO reqVO, Long userId);

    void deleteSchedule(Long id, Long userId);

    ForayScheduleRespVO getSchedule(Long id, Long userId);

    PageResult<ForayScheduleRespVO> getSchedulePage(ForaySchedulePageReqVO reqVO, Long userId);

    /**
     * 取与时间窗重叠的日程（日历 / 甘特用）。
     */
    List<ForayScheduleRespVO> getScheduleListOverlapping(LocalDateTime from, LocalDateTime to, Long userId);

}
