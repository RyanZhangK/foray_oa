package cn.foray.oa.server.service.milestone;

import cn.foray.oa.server.controller.admin.core.vo.ForayMilestonePageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayMilestoneSaveReqVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

/**
 * Foray 里程碑 Service。
 */
public interface ForayMilestoneService {

    Long createMilestone(ForayMilestoneSaveReqVO reqVO, Long userId);

    void updateMilestone(ForayMilestoneSaveReqVO reqVO, Long userId);

    void deleteMilestone(Long id, Long userId);

    ForayMilestoneRespVO getMilestone(Long id, Long userId);

    PageResult<ForayMilestoneRespVO> getMilestonePage(ForayMilestonePageReqVO reqVO, Long userId);

}
