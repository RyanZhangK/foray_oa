package cn.iocoder.yudao.module.foray.attendance.api;

import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceWeeklySummaryDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendanceWeeklySummaryMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * {@link ForayAttendanceWeekApi} 的实现：只读、只取「最新版本」。
 *
 * <p>刻意只查最新版本而不查全部：兄弟模块关心的是「现在这个人达没达标」，
 * 历史版本是考勤模块自己的追溯需求。也刻意<b>不</b>在查询里现算：
 * RPC 调用方拿到的不该是「预览」，而应是「结论」。
 */
@Service
@Validated
public class ForayAttendanceWeekApiImpl implements ForayAttendanceWeekApi {

    @Resource
    private ForayAttendanceWeeklySummaryMapper weeklySummaryMapper;

    @Override
    public ForayAttendanceWeekDTO fetchWeekSummary(Long userId, LocalDateTime weekStart) {
        if (userId == null || weekStart == null) {
            return null;
        }
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart.toLocalDate());
        ForayAttendanceWeeklySummaryDO summary = weeklySummaryMapper.selectLatestByUserIdAndWeekStart(userId, start);
        if (summary == null) {
            return null;
        }
        return BeanUtils.toBean(summary, ForayAttendanceWeekDTO.class);
    }

}
