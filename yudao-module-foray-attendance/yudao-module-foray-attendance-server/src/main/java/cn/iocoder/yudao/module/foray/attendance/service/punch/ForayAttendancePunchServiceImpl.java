package cn.iocoder.yudao.module.foray.attendance.service.punch;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.attendance.service.week.ForayAttendanceChangeRecalcService;
import cn.iocoder.yudao.module.foray.attendance.business.ForayAttendanceCalculator;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCorrectReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchCreateReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.dal.mysql.ForayAttendancePunchMapper;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchSourceEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchTypeEnum;
import cn.iocoder.yudao.module.foray.attendance.util.ForayAttendancePunchTimes;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_ALREADY_VOIDED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_CLIENT_REQUEST_REQUIRED;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_CORRECTION_IN_PAST_WEEK;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_CORRECTABLE;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_EXISTS;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_NOT_OWNER;
import static cn.iocoder.yudao.module.foray.attendance.enums.ErrorCodeConstants.PUNCH_TIME_IN_FUTURE;

/**
 * 打卡 Service 实现。
 *
 * <p>两个不能让步的约束：
 * <ol>
 *   <li><b>不许替他人打卡</b>：{@code userId} 只从登录态取。打卡 VO 上根本没有这个字段，
 *       实现类也不会从任何入参读它——想破坏这条规则只能改代码，不能靠传参。</li>
 *   <li><b>打卡是事实，不是状态</b>：一条打卡一旦落库就是历史。更正走「追加 + 作废」，
 *       绝不 UPDATE 时间字段，否则周结算的历史版本会与新数据自相矛盾。</li>
 * </ol>
 *
 * <p>时间一律以服务端 {@link Clock}（固定 Asia/Shanghai）为准，不信任客户端时间：
 * 前端能改自己的系统时间，服务端的时间不能；真正的补卡走「更正」而不是「允许客户端指定时间」。
 */
@Service
@Slf4j
public class ForayAttendancePunchServiceImpl implements ForayAttendancePunchService {

    /**
     * 允许的时钟漂移：超过这个量级的「未来打卡」说明客户端时间不准或有意伪造。
     */
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);

    @Resource
    private ForayAttendancePunchMapper punchMapper;

    @Resource
    private Clock clock;

    /**
     * 变更重算入口：打卡创建/更正事务提交后只重算受影响用户周（已结算且指纹变化才建新版本）。
     * 可空（既有单测直接 new 或反射注入字段，不注入时视为无重算依赖）。
     */
    @Resource
    private ForayAttendanceChangeRecalcService changeRecalcService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createPunch(ForayAttendancePunchCreateReqVO reqVO) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (reqVO == null || StrUtil.isBlank(reqVO.getClientRequestId())) {
            throw exception(PUNCH_CLIENT_REQUEST_REQUIRED);
        }
        String clientRequestId = StrUtil.trim(reqVO.getClientRequestId());
        LocalDateTime punchTime = LocalDateTime.now(clock);
        // 快速路径：同一请求号重放直接返回原记录（事务已提交的老请求能命中这里）
        ForayAttendancePunchDO existing = punchMapper.selectByUserIdAndClientRequestId(userId, clientRequestId);
        if (existing != null) {
            log.info("[createPunch][用户({}) 请求号({}) 命中幂等，返回已有记录({})]",
                    userId, clientRequestId, existing.getId());
            return existing.getId();
        }
        // 同一用户、同一秒、同一类型的重复点击：与其抛唯一键错误，不如当成同一次打卡
        ForayAttendancePunchDO sameInstant = punchMapper.selectByUserIdAndPunchTimeAndPunchType(
                userId, punchTime, reqVO.getPunchType());
        if (sameInstant != null) {
            log.info("[createPunch][用户({}) 同一时刻已有同类打卡({})，视为重复提交]", userId, sameInstant.getId());
            return sameInstant.getId();
        }
        ForayAttendancePunchDO punch = ForayAttendancePunchDO.builder()
                .userId(userId)
                .punchTime(punchTime)
                .punchType(ForayAttendancePunchTypeEnum.valueOf(reqVO.getPunchType()).getType())
                .source(reqVO.getSource() == null ? ForayAttendancePunchSourceEnum.WEB.getSource() : reqVO.getSource())
                .deviceId(reqVO.getDeviceId())
                .clientRequestId(clientRequestId)
                .status(ForayAttendancePunchStatusEnum.NORMAL.getStatus())
                .build();
        try {
            punchMapper.insert(punch);
        } catch (DuplicateKeyException ex) {
            // 唯一键竞态回落：两个并发请求都没查到、都去插，只有一个成功。
            // 失败方回查并返回赢家的记录——「同一请求重放」本就应当幂等，没必要让用户看到错误。
            ForayAttendancePunchDO winner = punchMapper.selectByUserIdAndClientRequestId(userId, clientRequestId);
            if (winner == null) {
                winner = punchMapper.selectByUserIdAndPunchTimeAndPunchType(userId, punchTime, reqVO.getPunchType());
            }
            if (winner == null) {
                throw ex;
            }
            log.warn("[createPunch][用户({}) 请求号({}) 并发撞唯一键，回落至已有记录({})]",
                    userId, clientRequestId, winner.getId());
            recalcAfterPunch(userId, List.of(punch.getPunchTime().toLocalDate()));
            return winner.getId();
        }
        recalcAfterPunch(userId, List.of(punch.getPunchTime().toLocalDate()));
        return punch.getId();
    }

    /** 打卡变更的事务提交后重算（见 {@link ForayAttendanceChangeRecalcService}）。 */
    private void recalcAfterPunch(Long userId, List<LocalDate> weekSourceDates) {
        if (changeRecalcService != null) {
            changeRecalcService.recalcForUserWeeks(userId, weekSourceDates);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long correctPunch(Long id, ForayAttendancePunchCorrectReqVO reqVO) {
        ForayAttendancePunchDO original = validatePunchExists(id);
        // 只能更正本人的打卡：punch:correct 通常是员工自助权限，不比对 owner 就等于把「改谁的工时」交给调用方
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        if (!Objects.equals(original.getUserId(), loginUserId)) {
            log.warn("[correctPunch][登录人({}) 试图更正他人({}) 的打卡({})，拒绝]", loginUserId, original.getUserId(), id);
            throw exception(PUNCH_NOT_OWNER);
        }
        if (Objects.equals(original.getStatus(), ForayAttendancePunchStatusEnum.VOIDED.getStatus())) {
            throw exception(PUNCH_ALREADY_VOIDED);
        }
        if (original.getCorrectedFromId() != null) {
            // 一条更正记录不能再被更正：想改就改源头，否则会形成链式更正，追溯时谁也说不清
            throw exception(PUNCH_NOT_CORRECTABLE);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (ForayAttendancePunchTimes.isTooFarInFuture(reqVO.getNewPunchTime(), now)) {
            throw exception(PUNCH_TIME_IN_FUTURE);
        }
        LocalDate originWeek = ForayAttendanceCalculator.weekStartOf(original.getPunchTime().toLocalDate());
        LocalDate newWeek = ForayAttendanceCalculator.weekStartOf(reqVO.getNewPunchTime().toLocalDate());
        if (newWeek.isBefore(originWeek)) {
            // 允许把打卡挪到更早的周，但那是另一周的账：必须重跑那一周的结算才会生效，
            // 这里明确拒绝并提示，避免「改完以为生效了」的错觉。
            throw exception(PUNCH_CORRECTION_IN_PAST_WEEK);
        }
        if (newWeek.isBefore(ForayAttendanceCalculator.weekStartOf(now.toLocalDate()))) {
            // 历史周已经出过结论：允许更正但不能静默改，需要重跑该周结算形成新版本
            log.info("[correctPunch][打卡({}) 更正落在历史周({})，更正后需重跑该周结算]", id, newWeek);
        }
        ForayAttendancePunchDO replacement = ForayAttendancePunchDO.builder()
                .userId(original.getUserId())
                .punchTime(reqVO.getNewPunchTime())
                .punchType(ForayAttendancePunchTypeEnum.valueOf(reqVO.getNewPunchType()).getType())
                .source(ForayAttendancePunchSourceEnum.CORRECTION.getSource())
                .deviceId(original.getDeviceId())
                .clientRequestId("correction-" + original.getId() + "-" + System.nanoTime())
                .correctedFromId(original.getId())
                .correctionNote(reqVO.getReason())
                .status(ForayAttendancePunchStatusEnum.NORMAL.getStatus())
                .build();
        punchMapper.insert(replacement);
        // 只动 status：punchTime 保持原值，历史快照里的那一行永远能对上
        ForayAttendancePunchDO voidUpdate = new ForayAttendancePunchDO();
        voidUpdate.setId(original.getId());
        voidUpdate.setStatus(ForayAttendancePunchStatusEnum.VOIDED.getStatus());
        punchMapper.updateById(voidUpdate);
        // 更正涉及原记录与替代记录 -> 两边的受影响周都通知变更重算（同一周时自动去重）
        recalcAfterPunch(original.getUserId(), List.of(original.getPunchTime().toLocalDate(),
                replacement.getPunchTime().toLocalDate()));
        return replacement.getId();
    }

    @Override
    public PageResult<ForayAttendancePunchDO> getMyPunchPage(ForayAttendancePunchPageReqVO reqVO) {
        // 忽略入参里的 userId：本人查询接口不允许查别人
        return punchMapper.selectPage(SecurityFrameworkUtils.getLoginUserId(), reqVO);
    }

    @Override
    public PageResult<ForayAttendancePunchDO> getPunchPage(ForayAttendancePunchPageReqVO reqVO) {
        return punchMapper.selectPage(reqVO);
    }

    @Override
    public List<ForayAttendancePunchDO> getPunchList(Long userId, LocalDate weekStart) {
        LocalDate start = ForayAttendanceCalculator.weekStartOf(weekStart);
        // 左扩两天：承接「上周签到、本周签退」的跨周会话（周日签到最晚可跨到周一，再往前留一天冗余）；
        // 右端严格截止下周一 00:00，跨到下周的部分由纯函数按周切割
        return punchMapper.selectListByUserIdAndTimeRange(userId,
                ForayAttendanceCalculator.weekBegin(start).minusDays(ForayAttendanceCalculator.PAIR_LOOKBACK_DAYS),
                ForayAttendanceCalculator.weekEndExclusive(start));
    }

    @Override
    public ForayAttendancePunchDO getLastPunch(Long userId, Integer punchType) {
        return punchMapper.selectLastByUserIdAndPunchType(userId, punchType);
    }

    private ForayAttendancePunchDO validatePunchExists(Long id) {
        ForayAttendancePunchDO punch = punchMapper.selectById(id);
        if (punch == null) {
            throw exception(PUNCH_NOT_EXISTS);
        }
        return punch;
    }

}