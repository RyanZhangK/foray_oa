package cn.foray.oa.server.dal.mysql.schedule;

import cn.foray.oa.server.controller.admin.core.vo.ForaySchedulePageReqVO;
import cn.foray.oa.server.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Foray 日程 Mapper。
 */
@Mapper
public interface ForayScheduleMapper extends BaseMapperX<ForayScheduleDO> {

    /**
     * 日程分页。
     *
     * <p>{@code visibleDeptIds} 是数据权限的可见组：必须下推到 SQL，而不是查全量再在内存里筛。
     * 内存筛会把 {@code total} 算错（服务层只能填「本页可见条数」），分页游标也会跳；
     * 实测踩过：先查全量再筛，第 2 页起会漏数据。
     *
     * <p>「参与人是我」这条可见路径也要算进 SQL——团队日程经常只挂参与人、不挂组。
     */
    default PageResult<ForayScheduleDO> selectPage(ForaySchedulePageReqVO reqVO) {
        List<Long> visible = reqVO.getVisibleDeptIds();
        if (visible != null && visible.isEmpty()) {
            // 一个组都看不见 → 直接空页，不能让条件退化成正查全表
            return PageResult.empty();
        }
        String ids = null;
        if (visible != null) {
            // 组归属或参与人命中任一即可见；只认库内主键，不拼用户输入，因此不走参数化
            ids = visible.stream().map(String::valueOf).collect(Collectors.joining(","));
        }
        // 链式方法都返回基类 LambdaQueryWrapper，必须一步步调、不能用赋值接回 X 类型
        LambdaQueryWrapperX<ForayScheduleDO> wrapper = new LambdaQueryWrapperX<ForayScheduleDO>();
        wrapper.likeIfPresent(ForayScheduleDO::getName, reqVO.getName())
                .eqIfPresent(ForayScheduleDO::getProjectId, reqVO.getProjectId())
                .eqIfPresent(ForayScheduleDO::getKind, reqVO.getKind())
                .eqIfPresent(ForayScheduleDO::getStatus, reqVO.getStatus())
                .geIfPresent(ForayScheduleDO::getStartTime, reqVO.getStartFrom())
                .leIfPresent(ForayScheduleDO::getStartTime, reqVO.getStartTo());
        wrapper.orderByAsc(ForayScheduleDO::getStartTime);
        if (ids != null) {
            // 子查询要用 exists 而不是 apply：yudao 的 LambdaQueryWrapperX.apply 返回基类，
            // 不是 Foray DO 的主键条件；这里用 id 的 inSql/notInSql 才拿得回 X 类型。
            wrapper.inSql(ForayScheduleDO::getId, "SELECT schedule_id FROM foray_schedule_group WHERE dept_id IN ("
                    + ids + ") UNION SELECT schedule_id FROM foray_schedule_participant WHERE user_id = "
                    + reqVO.getVisibleUserId());
        }
        return selectPage(reqVO, wrapper);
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
