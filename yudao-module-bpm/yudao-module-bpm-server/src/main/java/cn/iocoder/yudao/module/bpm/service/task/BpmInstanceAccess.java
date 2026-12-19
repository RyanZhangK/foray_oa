package cn.iocoder.yudao.module.bpm.service.task;

import cn.iocoder.yudao.module.bpm.dal.dataobject.task.BpmProcessInstanceCopyDO;
import cn.iocoder.yudao.module.bpm.dal.mysql.task.BpmProcessInstanceCopyMapper;
import cn.iocoder.yudao.module.bpm.framework.flowable.core.util.FlowableUtils;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.flowable.engine.HistoryService;
import org.springframework.stereotype.Component;

import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/** 流程查询权限不是全租户实例读取权。只查关联，不加载变量。 */
@Component
@RequiredArgsConstructor
public class BpmInstanceAccess {
    private final cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService permissions;
    private final HistoryService history;
    private final BpmProcessInstanceCopyMapper copies;

    public boolean canRead(String id) {
        Long userId = getLoginUserId();
        if (id == null || id.isBlank() || userId == null) {
            return false;
        }
        String tenant = FlowableUtils.getTenantId();
        var instance = history.createHistoricProcessInstanceQuery().processInstanceId(id)
                .processInstanceTenantId(tenant).singleResult();
        if (instance == null) {
            return false;
        }
        String actor = userId.toString();
        return actor.equals(instance.getStartUserId())
                || permissions.hasPermission("bpm:process-instance:manager-query")
                || history.createHistoricTaskInstanceQuery()
                .processInstanceId(id).taskTenantId(tenant).taskAssignee(actor).count() > 0
                || copies.exists(Wrappers.<BpmProcessInstanceCopyDO>lambdaQuery()
                .eq(BpmProcessInstanceCopyDO::getProcessInstanceId, id)
                .eq(BpmProcessInstanceCopyDO::getUserId, userId));
    }
}
