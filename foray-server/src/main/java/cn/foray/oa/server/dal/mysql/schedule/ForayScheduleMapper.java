package cn.foray.oa.server.dal.mysql.schedule;

import cn.foray.oa.server.controller.admin.core.vo.ForaySchedulePageReqVO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

/**
 * Foray 日程 Mapper。
 */
@Mapper
public interface ForayScheduleMapper extends BaseMapperX<ForayScheduleDO> {

    default PageResult<ForayScheduleDO> selectPage(ForaySchedulePageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayScheduleDO>()
                .likeIfPresent(ForayScheduleDO::getName, reqVO.getName())
                .eqIfPresent(ForayScheduleDO::getProjectId, reqVO.getProjectId())
                .eqIfPresent(ForayScheduleDO::getKind, reqVO.getKind())
                .eqIfPresent(ForayScheduleDO::getStatus, reqVO.getStatus())
                .geIfPresent(ForayScheduleDO::getStartTime, reqVO.getStartFrom())
                .leIfPresent(ForayScheduleDO::getStartTime, reqVO.getStartTo())
                .orderByAsc(ForayScheduleDO::getStartTime));
    }

    /**
     * 取与给定时间窗重叠的日程：{@code start < to AND (end >= from OR end IS NULL)}。
     *
     * <p>日历页与甘特页按时间窗查，不能只按开始时间过滤——
     * 一场 3 天的比赛在窗口第二天也必须出现。
     */
    default java.util.List<ForayScheduleDO> selectListOverlapping(LocalDateTime from, LocalDateTime to) {
        return selectList(new LambdaQueryWrapperX<ForayScheduleDO>()
                .ltIfPresent(ForayScheduleDO::getStartTime, to)
                .geIfPresent(ForayScheduleDO::getEndTime, from)
                .orderByAsc(ForayScheduleDO::getStartTime));
    }

}
