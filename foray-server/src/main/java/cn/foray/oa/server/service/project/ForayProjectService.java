package cn.foray.oa.server.service.project;

import cn.foray.oa.server.controller.admin.core.vo.ForayProjectPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayProjectSaveReqVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

/**
 * Foray 项目 Service。
 *
 * <p>接口与实现分开是为了让 Controller 只依赖接口，也让按组数据权限的过滤点固定在一处
 * （实现类的 {@code buildQueryScope}），不会被某个新接口绕过。
 */
public interface ForayProjectService {

    /**
     * 创建项目。
     *
     * @param userId 操作人（用于数据权限校验与 BaseDO 审计列）
     */
    Long createProject(ForayProjectSaveReqVO reqVO, Long userId);

    /**
     * 更新项目。
     */
    void updateProject(ForayProjectSaveReqVO reqVO, Long userId);

    /**
     * 删除项目（逻辑删）。
     */
    void deleteProject(Long id, Long userId);

    /**
     * 查询项目详情，进度按多项目关联口径算好一并返回。
     *
     * @throws cn.iocoder.yudao.framework.common.exception.ServiceException 项目不存在或无权查看
     */
    ForayProjectRespVO getProject(Long id, Long userId);

    /**
     * 分页查询项目，组员只看到本组主责或参与协作的项目。
     */
    PageResult<ForayProjectRespVO> getProjectPage(ForayProjectPageReqVO reqVO, Long userId);

}