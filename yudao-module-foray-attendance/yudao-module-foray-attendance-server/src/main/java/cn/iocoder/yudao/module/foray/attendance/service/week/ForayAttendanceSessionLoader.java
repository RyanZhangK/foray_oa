package cn.iocoder.yudao.module.foray.attendance.service.week;

import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchEvent;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendancePunchRow;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一会话加载器：跨周界、跨日界连续配对，再按自然日归属。
 *
 * <p>为什么需要它：旧结算按「周窗口」裁剪打卡后再配对，周五 23:00 签到、周一 01:00 签退的
 * 合法闭合会话会被周界切断（周五那周丢掉周一凌晨的时长、下一周把签退当成游离签退）。
 * 这里改为：一次取数 + 左右边界补取 + {@link ForayAttendanceCalculator#pairAll} 连续配对 +
 * {@link ForayAttendanceCalculator#sessionsTouching} 按自然日归属；结算、预览、热力图、日详情
 * 共用同一个入口。
 *
 * <p>只读：没有任何写库动作，也不依赖规则 / 结算服务。
 */
@Component
public class ForayAttendanceSessionLoader {

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    /**
     * 取与日期闭区间 {@code [fromDate, toDate]} 有交集的完整会话。
     *
     * @param userId   用户编号
     * @param fromDate 起始业务日（含）
     * @param toDate   结束业务日（含）
     * @return 完整会话（保留范围外的签到/签退时刻），按锚定日与时刻稳定排序
     */
    public List<ForayAttendancePunchRow> loadSessions(Long userId, LocalDate fromDate, LocalDate toDate) {
        return load(userId, fromDate, toDate).sessions();
    }

    /**
     * 取完整会话及其原始有效打卡（同一批范围查询，不重复取数）。
     *
     * <p>热力图的 {@code punchCount}/{@code hasCorrection} 需要当日有效打卡原始行（重复签到、未构成会话的
     * 单次打卡都要计数），这些行就在本方法第 1 步的范围查询结果里；返回给调用方复用，避免额外查询。</p>
     */
    public LoadResult load(Long userId, LocalDate fromDate, LocalDate toDate) {
        if (fromDate == null || toDate == null) {
            throw new IllegalArgumentException("加载区间不能为空");
        }
        if (toDate.isBefore(fromDate)) {
            throw new IllegalArgumentException("加载区间结束日期不能早于开始日期");
        }
        LocalDate toDateExclusive = toDate.plusDays(1);
        LocalDateTime rangeStart = fromDate.atStartOfDay();
        LocalDateTime rangeEndExclusive = toDateExclusive.atStartOfDay();

        // 1. 范围内有效打卡
        List<ForayAttendancePunchDO> punches = punchMapper.selectListByUserIdAndTimeRange(
                userId, rangeStart, rangeEndExclusive);
        List<ForayAttendancePunchEvent> events = toEvents(punches);

        // 2. 左边界：最后一条有效签退之后的第一条有效签到 = 跨入范围的挂起签到
        ForayAttendancePunchDO lastCheckOut = punchMapper.selectLastValidCheckOutBefore(userId, rangeStart);
        ForayAttendancePunchDO pendingIn = punchMapper.selectFirstValidCheckInAfter(userId,
                lastCheckOut == null ? null : lastCheckOut.getPunchTime(),
                lastCheckOut == null ? null : lastCheckOut.getId(),
                rangeStart);
        if (pendingIn != null) {
            events.add(ForayAttendancePunchEvent.of(pendingIn.getId(), pendingIn.getPunchTime(),
                    pendingIn.getPunchType()));
        }

        // 3. 一次性连续配对
        List<ForayAttendancePunchRow> sessions = ForayAttendanceCalculator.pairAll(events);

        // 4. 右边界：若仍有未闭合签到，取范围后第一条有效签退补全会话
        boolean hasOpenCheckIn = false;
        for (ForayAttendancePunchRow session : sessions) {
            if (session.checkInAt() != null && session.checkOutAt() == null) {
                hasOpenCheckIn = true;
                break;
            }
        }
        if (hasOpenCheckIn) {
            ForayAttendancePunchDO afterOut = punchMapper.selectFirstValidCheckOutAtOrAfter(
                    userId, rangeEndExclusive);
            if (afterOut != null) {
                events.add(ForayAttendancePunchEvent.of(afterOut.getId(), afterOut.getPunchTime(),
                        afterOut.getPunchType()));
                sessions = ForayAttendanceCalculator.pairAll(events);
            }
        }

        // 5. 与取数共用右开边界，只保留与范围有交集的完整会话
        return new LoadResult(ForayAttendanceCalculator.sessionsTouching(sessions, fromDate, toDateExclusive),
                punches == null ? new ArrayList<>() : punches);
    }

    /** 统一加载结果：完整会话 + 范围内的有效打卡原始行（status=0）。 */
    public record LoadResult(List<ForayAttendancePunchRow> sessions, List<ForayAttendancePunchDO> rangePunches) {
    }

    private static List<ForayAttendancePunchEvent> toEvents(List<ForayAttendancePunchDO> punches) {
        List<ForayAttendancePunchEvent> events = new ArrayList<>();
        if (punches == null) {
            return events;
        }
        for (ForayAttendancePunchDO punch : punches) {
            if (punch == null) {
                continue;
            }
            events.add(ForayAttendancePunchEvent.of(punch.getId(), punch.getPunchTime(), punch.getPunchType()));
        }
        return events;
    }

}
