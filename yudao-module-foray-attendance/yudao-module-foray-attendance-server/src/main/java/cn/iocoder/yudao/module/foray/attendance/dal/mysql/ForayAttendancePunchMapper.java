package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.punch.vo.ForayAttendancePunchPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendancePunchDO;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchStatusEnum;
import cn.iocoder.yudao.module.foray.attendance.enums.ForayAttendancePunchTypeEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 打卡记录 Mapper。
 *
 * <p>这里只写「按条件捞数据」的查询；幂等判定、禁止替他人打卡这些<b>业务判断</b>
 * 全部放在 Service 层，Mapper 保持薄。
 */
@Mapper
public interface ForayAttendancePunchMapper extends BaseMapperX<ForayAttendancePunchDO> {

    /**
     * 按客户端请求号查重（幂等重放的快速路径；并发时仍由唯一键兜底）。
     *
     * <p>不加 {@code status} 过滤：请求号一旦用过，无论那条记录后来是否被作废，都不允许再用第二次，
     * 否则重放会得到一条「新」记录，指纹变化，多出一个版本。
     */
    default ForayAttendancePunchDO selectByUserIdAndClientRequestId(Long userId, String clientRequestId) {
        return selectOne(ForayAttendancePunchDO::getUserId, userId,
                ForayAttendancePunchDO::getClientRequestId, clientRequestId);
    }

    /**
     * 查同一用户同一时刻同一类型的打卡（重复点击的兜底判重）。
     */
    default ForayAttendancePunchDO selectByUserIdAndPunchTimeAndPunchType(Long userId, LocalDateTime punchTime,
                                                                         Integer punchType) {
        return selectOne(ForayAttendancePunchDO::getUserId, userId,
                ForayAttendancePunchDO::getPunchTime, punchTime,
                ForayAttendancePunchDO::getPunchType, punchType);
    }

    /**
     * 查某用户某时刻某类型的<b>有效</b>（status=0）打卡：补卡申请提交与审批生效前的判重。
     *
     * <p>与 {@link #selectByUserIdAndPunchTimeAndPunchType} 的区别：后者不过滤状态（打卡幂等要覆盖已作废行），
     * 这里只关心仍生效的打卡——已作废的记录不影响补卡。
     */
    default ForayAttendancePunchDO selectNormalByUserIdAndPunchTimeAndPunchType(Long userId, LocalDateTime punchTime,
                                                                              Integer punchType) {
        List<ForayAttendancePunchDO> list = selectList(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .eq(ForayAttendancePunchDO::getPunchTime, punchTime)
                .eq(ForayAttendancePunchDO::getPunchType, punchType)
                .eq(ForayAttendancePunchDO::getStatus, ForayAttendancePunchStatusEnum.NORMAL.getStatus()));
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    /**
     * 查某用户在一段时间内的全部打卡（含签退落在窗口内、签到在窗口前的跨日会话）。
     *
     * <p>窗口刻意<b>左扩一天</b>再由纯函数过滤：夜里 23:00 签到、次日 01:00 签退的会话，
     * 签到在上一周，但它的时长有 1 小时属于本周，不能因为签到不在窗口内就丢掉。
     *
     * @param fromInclusive 起始时刻（含），调用方传入「周一 00:00 减 1 天」
     * @param toExclusive   结束时刻（不含），调用方传入「下周一 00:00」
     */
    default List<ForayAttendancePunchDO> selectListByUserIdAndTimeRange(Long userId,
                                                                        LocalDateTime fromInclusive,
                                                                        LocalDateTime toExclusive) {
        return selectList(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .in(ForayAttendancePunchDO::getStatus, List.of(0))
                .ge(ForayAttendancePunchDO::getPunchTime, fromInclusive)
                .lt(ForayAttendancePunchDO::getPunchTime, toExclusive)
                .orderByAsc(ForayAttendancePunchDO::getPunchTime)
                .orderByAsc(ForayAttendancePunchDO::getId));
    }

    /**
     * 查某用户在一段时间内的全部打卡（含已作废行），用于单日详情的原始时间线。
     */
    default List<ForayAttendancePunchDO> selectListByUserIdAndTimeRangeIncludeVoided(Long userId,
                                                                                     LocalDateTime fromInclusive,
                                                                                     LocalDateTime toExclusive) {
        return selectList(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .in(ForayAttendancePunchDO::getStatus, List.of(0, 1))
                .ge(ForayAttendancePunchDO::getPunchTime, fromInclusive)
                .lt(ForayAttendancePunchDO::getPunchTime, toExclusive)
                .orderByAsc(ForayAttendancePunchDO::getPunchTime)
                .orderByAsc(ForayAttendancePunchDO::getId));
    }

    /**
     * 取某时刻之前最后一条有效签退（跨越加载区间左边界时判断挂起签到用）。
     */
    default ForayAttendancePunchDO selectLastValidCheckOutBefore(Long userId, LocalDateTime beforeExclusive) {
        return selectOne(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .eq(ForayAttendancePunchDO::getPunchType, ForayAttendancePunchTypeEnum.CHECK_OUT.getType())
                .eq(ForayAttendancePunchDO::getStatus, 0)
                .lt(ForayAttendancePunchDO::getPunchTime, beforeExclusive)
                .orderByDesc(ForayAttendancePunchDO::getPunchTime)
                .orderByDesc(ForayAttendancePunchDO::getId)
                .last("LIMIT 1"));
    }

    /**
     * 取某时刻之前、严格晚于给定 (afterTime, afterId) 的最早一条有效签到。
     *
     * <p>after 为空时取最早一条；同一时刻按 id 比较，避免重复签到场景下取错挂起起点。
     */
    default ForayAttendancePunchDO selectFirstValidCheckInAfter(Long userId, LocalDateTime afterTime,
                                                                Long afterId, LocalDateTime beforeExclusive) {
        LambdaQueryWrapperX<ForayAttendancePunchDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(ForayAttendancePunchDO::getUserId, userId);
        wrapper.eq(ForayAttendancePunchDO::getPunchType, ForayAttendancePunchTypeEnum.CHECK_IN.getType());
        wrapper.eq(ForayAttendancePunchDO::getStatus, 0);
        wrapper.lt(ForayAttendancePunchDO::getPunchTime, beforeExclusive);
        if (afterTime != null) {
            long afterIdValue = afterId == null ? 0L : afterId;
            wrapper.and(w -> w.gt(ForayAttendancePunchDO::getPunchTime, afterTime)
                    .or(x -> x.eq(ForayAttendancePunchDO::getPunchTime, afterTime)
                            .gt(ForayAttendancePunchDO::getId, afterIdValue)));
        }
        wrapper.orderByAsc(ForayAttendancePunchDO::getPunchTime)
                .orderByAsc(ForayAttendancePunchDO::getId)
                .last("LIMIT 1");
        return selectOne(wrapper);
    }

    /**
     * 取某时刻及之后最早的一条有效签退（跨越加载区间右边界时闭合挂起会话用）。
     */
    default ForayAttendancePunchDO selectFirstValidCheckOutAtOrAfter(Long userId, LocalDateTime atOrAfter) {
        return selectOne(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .eq(ForayAttendancePunchDO::getPunchType, ForayAttendancePunchTypeEnum.CHECK_OUT.getType())
                .eq(ForayAttendancePunchDO::getStatus, 0)
                .ge(ForayAttendancePunchDO::getPunchTime, atOrAfter)
                .orderByAsc(ForayAttendancePunchDO::getPunchTime)
                .orderByAsc(ForayAttendancePunchDO::getId)
                .last("LIMIT 1"));
    }

    /**
     * 本人打卡分页。
     */
    default PageResult<ForayAttendancePunchDO> selectPage(Long userId, ForayAttendancePunchPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .betweenIfPresent(ForayAttendancePunchDO::getPunchTime, reqVO.getPunchTime())
                .eqIfPresent(ForayAttendancePunchDO::getPunchType, reqVO.getPunchType())
                .eqIfPresent(ForayAttendancePunchDO::getStatus, reqVO.getStatus())
                .orderByDesc(ForayAttendancePunchDO::getPunchTime)
                .orderByDesc(ForayAttendancePunchDO::getId));
    }

    /**
     * 管理端打卡分页（按人 / 时间段）。
     */
    default PageResult<ForayAttendancePunchDO> selectPage(ForayAttendancePunchPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eqIfPresent(ForayAttendancePunchDO::getUserId, reqVO.getUserId())
                .betweenIfPresent(ForayAttendancePunchDO::getPunchTime, reqVO.getPunchTime())
                .eqIfPresent(ForayAttendancePunchDO::getPunchType, reqVO.getPunchType())
                .eqIfPresent(ForayAttendancePunchDO::getStatus, reqVO.getStatus())
                .orderByDesc(ForayAttendancePunchDO::getPunchTime)
                .orderByDesc(ForayAttendancePunchDO::getId));
    }

    /**
     * 取一段时间内<b>有打卡</b>的用户编号（去重）。批次结算的「候选名单」之一。
     *
     * <p><b>不带 tenant_id 过滤</b>：本系统是单组织部署（{@code yudao.tenant.enable=false}，
     * 见 {@code backend.md} §5），此时 {@code TenantContextHolder.getTenantId()} 返回 {@code null}，
     * 若把租户写进条件，{@code tenant_id = NULL} 恒不成立，候选名单会永远为空，
     * 导致「所有用户都没有周汇总」却不报任何错。历史数据里 tenant_id 存在 0 与 1 两种取值，
     * 加入该条件还会把其中一半的数据漏掉，故这里显式不加。
     */
    @Select("SELECT DISTINCT user_id FROM foray_attendance_punch "
            + "WHERE deleted = 0 AND status = 0 AND punch_time >= #{fromInclusive} AND punch_time < #{toExclusive} "
            + "ORDER BY user_id")
    List<Long> selectDistinctUserIdsByTimeRange(@Param("fromInclusive") LocalDateTime fromInclusive,
                                               @Param("toExclusive") LocalDateTime toExclusive);

    /**
     * 查某人某类型的最近一次打卡（页面回显「上次签到」。）
     */
    default ForayAttendancePunchDO selectLastByUserIdAndPunchType(Long userId, Integer punchType) {
        return selectOne(new LambdaQueryWrapperX<ForayAttendancePunchDO>()
                .eq(ForayAttendancePunchDO::getUserId, userId)
                .eq(ForayAttendancePunchDO::getPunchType, punchType)
                .eq(ForayAttendancePunchDO::getStatus, 0)
                .orderByDesc(ForayAttendancePunchDO::getPunchTime)
                .orderByDesc(ForayAttendancePunchDO::getId)
                .last("LIMIT 1"));
    }

}
