package cn.iocoder.yudao.module.foray.attendance.service.heatmap;

import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapDayRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapMemberRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.heatmap.vo.ForayAttendanceHeatmapRespVO;

import java.time.LocalDate;
import java.util.List;

/**
 * 考勤热力图与日详情只读服务（OA-30/31）。
 */
public interface ForayAttendanceHeatmapService {

    /**
     * 查询目标用户的热力图（只读，不结算、不写库、不读规则）。
     *
     * @param loginUserId  登录用户
     * @param targetUserId 目标用户
     * @param startDate    开始日期（含）；与 endDate 同时为空时默认最近 365 天
     * @param endDate      结束日期（含）
     */
    ForayAttendanceHeatmapRespVO getHeatmap(Long loginUserId, Long targetUserId, LocalDate startDate, LocalDate endDate);

    /**
     * 查询目标用户某一天的日详情（只读）。
     *
     * @param loginUserId  登录用户
     * @param targetUserId 目标用户；为空时默认登录用户
     * @param date         目标日期
     */
    ForayAttendanceHeatmapDayRespVO getHeatmapDay(Long loginUserId, Long targetUserId, LocalDate date);

    /**
     * 查询当前登录人可查看的成员列表（仅授权对象、仅本人或无权限时返回本人）。
     */
    List<ForayAttendanceHeatmapMemberRespVO> getMembers(Long loginUserId);

}
