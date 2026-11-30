package cn.foray.oa.server.service.overview;

import cn.foray.oa.server.controller.admin.overview.vo.ForayWorkbenchRespVO;

/**
 * 工作台 Service：个人视角的待办聚合。
 *
 * <p>与总览的区别：总览回答「队里整体怎么样」，工作台回答「我该先做什么」。
 * 因此这里的所有数字都必须以「与我有关」为前提，
 * 且口径要能和事项分页接口对得上（同样的未完成判定、同样的截止边界算法）。
 */
public interface ForayWorkbenchService {

    /**
     * 取当前用户的工作台。
     *
     * @param userId         当前登录用户
     * @param visibleDeptIds 该用户的可见部门集合；{@code null} 表示全部组可见
     */
    ForayWorkbenchRespVO getWorkbench(Long userId, java.util.List<Long> visibleDeptIds);

}