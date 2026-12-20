package cn.iocoder.yudao.module.bpm.api.org;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bpm.service.task.BpmTaskService;
import cn.iocoder.yudao.module.system.api.org.OrgMemberHandoverApi;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverReqDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberHandoverRespDTO;
import jakarta.annotation.Resource;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

/**
 * 在途任务明确交接 Api 实现：落在 BPM 侧，只改派处理人并留意见，不审批、不改流程状态。
 */
@Service
public class OrgMemberHandoverApiImpl implements OrgMemberHandoverApi {

    @Resource
    private BpmTaskService bpmTaskService;

    @Override
    public OrgMemberHandoverRespDTO handoverTask(OrgMemberHandoverReqDTO reqDTO) {
        String oldAssignee = bpmTaskService.handoverTask(reqDTO.getOperatorUserId(), reqDTO.getTaskId(),
                reqDTO.getAssigneeUserId(), reqDTO.getReason());
        Task task = bpmTaskService.getTask(reqDTO.getTaskId());
        OrgMemberHandoverRespDTO resp = new OrgMemberHandoverRespDTO();
        resp.setOldAssigneeUserId(StrUtil.isNotBlank(oldAssignee) ? Long.valueOf(oldAssignee) : null);
        resp.setChanged(!StrUtil.equals(oldAssignee, reqDTO.getAssigneeUserId().toString()));
        resp.setProcessInstanceId(task != null ? task.getProcessInstanceId() : null);
        return resp;
    }

}
