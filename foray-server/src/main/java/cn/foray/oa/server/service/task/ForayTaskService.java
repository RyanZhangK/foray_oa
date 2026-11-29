package cn.foray.oa.server.service.task;

import cn.foray.oa.module.core.business.api.CoreBusinessApi;
import cn.foray.oa.module.core.business.dto.ForayProjectProgressRespDTO;
import cn.foray.oa.module.core.business.dto.ForayTaskDueRespDTO;
import cn.foray.oa.module.core.business.dto.ForayWorkbenchSummaryRespDTO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskAcceptReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskPageReqVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskRespVO;
import cn.foray.oa.server.controller.admin.core.vo.ForayTaskSaveReqVO;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

import java.util.List;

/**
 * Foray 事项 Service。
 */
public interface ForayTaskService {

    /**
     * 创建事项（含多项目关联、协作组、负责人）。
     */
    Long createTask(ForayTaskSaveReqVO reqVO, Long userId);

    /**
     * 更新事项。
     */
    void updateTask(ForayTaskSaveReqVO reqVO, Long userId);

    /**
     * 删除事项（逻辑删）。
     */
    void deleteTask(Long id, Long userId);

    /**
     * 查询事项详情。
     */
    ForayTaskRespVO getTask(Long id, Long userId);

    /**
     * 分页查询事项。
     */
    PageResult<ForayTaskRespVO> getTaskPage(ForayTaskPageReqVO reqVO, Long userId);

    /**
     * 验收：写 {@code accept_result} + 落 {@code foray_task_accept_log}。
     *
     * <p>阶段 2 不接 Flowable，验收是普通业务动作；等接 BPM 时这张日志表继续用，口径不变。
     */
    void acceptTask(Long id, ForayTaskAcceptReqVO reqVO, Long userId);

    /**
     * 取某个事项的全部关联项目编号（主项目 + 多项目关联），已去重去空。
     */
    List<Long> getTaskProjectIds(Long taskId);

    /**
     * 跨模块契约实现所需的行快照，供 {@link CoreBusinessApi} 使用。
     */
    ForayProjectProgressRespDTO getProjectProgress(Long projectId);

    /**
     * 单个事项的截止判定。
     */
    ForayTaskDueRespDTO getTaskDue(Long taskId);

    /**
     * 工作台汇总（个人视角）。
     */
    ForayWorkbenchSummaryRespDTO getWorkbenchSummary(Long userId);

}