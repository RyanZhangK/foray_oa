package cn.foray.oa.server.dal.mysql.milestone;

import cn.foray.oa.server.dal.dataobject.milestone.ForayMilestoneDO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * Foray 里程碑 Mapper。
 */
@Mapper
public interface ForayMilestoneMapper extends BaseMapperX<ForayMilestoneDO> {

    default PageResult<ForayMilestoneDO> selectPage(
            cn.foray.oa.server.controller.admin.core.vo.ForayMilestonePageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<ForayMilestoneDO>()
                .likeIfPresent(ForayMilestoneDO::getName, reqVO.getName())
                .eqIfPresent(ForayMilestoneDO::getProjectId, reqVO.getProjectId())
                .eqIfPresent(ForayMilestoneDO::getKind, reqVO.getKind())
                .inIfPresent(ForayMilestoneDO::getVisibility, reqVO.getVisibilities())
                .orderByAsc(ForayMilestoneDO::getTargetDate)
                .orderByAsc(ForayMilestoneDO::getTargetTime));
    }

    default List<ForayMilestoneDO> selectListByKeys(Collection<String> keys) {
        return selectList(new LambdaQueryWrapperX<ForayMilestoneDO>()
                .inIfPresent(ForayMilestoneDO::getId, keys == null || keys.isEmpty() ? null
                        : keys.stream().map(Long::valueOf).toList()));
    }

}
