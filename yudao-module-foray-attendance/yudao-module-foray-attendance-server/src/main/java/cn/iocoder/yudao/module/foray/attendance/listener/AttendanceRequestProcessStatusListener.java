package cn.iocoder.yudao.module.foray.attendance.listener;

import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEvent;
import cn.iocoder.yudao.module.bpm.api.event.BpmProcessInstanceStatusEventListener;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestBpmConstants;
import cn.iocoder.yudao.module.foray.attendance.service.request.AttendanceRequestService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 假勤申请 BPM 审批结果监听器（OA-11a 契约 §4）。
 *
 * <p>只监听 {@code foray_attendance_request} 流程；BPM 在 Flowable 命令与 Spring 事务同一线程同步投递事件，
 * 审批通过 / 驳回完成时到达，回滚时不触发。事件里只做「反查申请 → 条件迁移状态 → 生效业务事实」，
 * 幂等与并发由 {@link AttendanceRequestService#handleProcessStatus} 的条件更新保证；
 * 审批通过后的业务写入失败会向外抛，让 BPM 审批与本地状态一起回滚（申请保持 PENDING）。
 */
@Component
@Slf4j
public class AttendanceRequestProcessStatusListener extends BpmProcessInstanceStatusEventListener {

    @Resource
    private AttendanceRequestService requestService;

    @Override
    protected String getProcessDefinitionKey() {
        return AttendanceRequestBpmConstants.PROCESS_KEY;
    }

    @Override
    protected void onEvent(BpmProcessInstanceStatusEvent event) {
        log.info("[onEvent][流程({}) 状态({}) 业务键({}) → 同步假勤申请]",
                event.getId(), event.getStatus(), event.getBusinessKey());
        requestService.handleProcessStatus(event.getId(), event.getBusinessKey(), event.getStatus(), event.getReason());
    }

}
