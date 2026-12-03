package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.leave.vo.ForayAttendanceLeavePageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.ForayAttendanceLeaveDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 请假记录 Mapper（一天一行）。
 */
@Mapper
public interface ForayAttendanceLeaveMapper extends BaseMapperX<ForayAttendanceLeaveDO> {

    /**
     * 取某人某周的请假日期（周结算的唯一输入之一）。
     */
    default List<ForayAttendanceLeaveDO> selectListByUserIdAndDateRange(Long userId,
                                                                        LocalDate fromInclusive,
                                                                        LocalDate toInclusive) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, userId)
                .between(ForayAttendanceLeaveDO::getLeaveDate, fromInclusive, toInclusive)
                .orderByAsc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 批量取多个用户在一段时间内的请假（周视图分页一次性回填 leaveDates，避免逐行查询）。
     *
     * @param userIds     用户编号；调用方需保证非空（{@code IN ()} 是非法 SQL）
     * @param fromInclusive 起（含）
     * @param toInclusive   止（含）
     */
    default List<ForayAttendanceLeaveDO> selectListByUserIdsAndDateRange(Collection<Long> userIds,
                                                                        LocalDate fromInclusive,
                                                                        LocalDate toInclusive) {
        return selectList(new LambdaQueryWrapperX<ForayAttendanceLeaveDO>()
                .in(ForayAttendanceLeaveDO::getUserId, userIds)
                .between(ForayAttendanceLeaveDO::getLeaveDate, fromInclusive, toInclusive)
                .orderByAsc(ForayAttendanceLeaveDO::getUserId)
                .orderByAsc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 取一段时间内<b>有请假</b>的用户编号（去重）。批次结算的「候选名单」之一。
     *
     * <p>只有请假、没有任何打卡的人也必须被结算：整周请假是一种合法的「达标」，
     * 漏掉他们就会让「全周请假」的人永远拿不到结论。
     *
     * <p><b>不带 tenant_id 过滤</b>：单组织部署下取不到租户上下文，
     * 写进条件会让名单恒空，原因详见 {@code ForayAttendancePunchMapper#selectDistinctUserIdsByTimeRange}。
     */
    @Select("SELECT DISTINCT user_id FROM foray_attendance_leave "
            + "WHERE deleted = 0 AND leave_date >= #{fromInclusive} AND leave_date <= #{toInclusive} "
            + "ORDER BY user_id")
    List<Long> selectDistinctUserIdsByDateRange(@Param("fromInclusive") LocalDate fromInclusive,
                                               @Param("toInclusive") LocalDate toInclusive);

    /**
     * 判重：某天是否已有请假（唯一键兜底之前的第一道）。
     */
    default ForayAttendanceLeaveDO selectByUserIdAndLeaveDate(Long userId, LocalDate leaveDate) {
        return selectOne(ForayAttendanceLeaveDO::getUserId, userId,
                ForayAttendanceLeaveDO::getLeaveDate, leaveDate);
    }

    /**
     * 本人请假分页。
     */
    default PageResult<ForayAttendanceLeaveDO> selectPage(Long userId, ForayAttendanceLeavePageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceLeaveDO>()
                .eq(ForayAttendanceLeaveDO::getUserId, userId)
                .betweenIfPresent(ForayAttendanceLeaveDO::getLeaveDate, reqVO.getLeaveDate())
                .eqIfPresent(ForayAttendanceLeaveDO::getLeaveKind, reqVO.getLeaveKind())
                .orderByDesc(ForayAttendanceLeaveDO::getLeaveDate));
    }

    /**
     * 管理端请假分页。
     */
    default PageResult<ForayAttendanceLeaveDO> selectPage(ForayAttendanceLeavePageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayAttendanceLeaveDO>()
                .eqIfPresent(ForayAttendanceLeaveDO::getUserId, reqVO.getUserId())
                .betweenIfPresent(ForayAttendanceLeaveDO::getLeaveDate, reqVO.getLeaveDate())
                .eqIfPresent(ForayAttendanceLeaveDO::getLeaveKind, reqVO.getLeaveKind())
                .orderByDesc(ForayAttendanceLeaveDO::getLeaveDate)
                .orderByAsc(ForayAttendanceLeaveDO::getUserId));
    }

}
