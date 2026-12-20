package cn.iocoder.yudao.module.foray.attendance.service.request;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestRespVO;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceSubmitVO;

/**
 * 假勤申请服务（OA-11a 契约 §4）。
 *
 * <p>审批通过才生效：提交只落申请并发动 BPM，不产生请假 / 打卡行；
 * BPM 审批通过回调后才写入业务事实并触发受影响周重算。
 */
public interface AttendanceRequestService {

    /**
     * 提交申请（请假 / 补卡）：校验 → 幂等 → 服务端解析审批人 → 落库 → 发起 BPM。
     *
     * @return 申请编号（同一 requestKey 重放返回已有申请编号）
     */
    Long submit(AttendanceSubmitVO vo);

    /**
     * 本人申请分页（强制按登录人过滤，不接受 userId 入参）。
     */
    PageResult<AttendanceRequestRespVO> getMyPage(AttendanceRequestPageReqVO reqVO);

    /**
     * 本人申请详情（仅本人可读；审批中附带实时处理人，含完整历史）。
     */
    AttendanceRequestRespVO get(Long id);

    /**
     * 申请人撤回审批中的申请：先取消 BPM，再条件迁移 PENDING → WITHDRAWN。
     */
    void withdraw(Long id);

    /**
     * 处理 BPM 状态回调（监听器入口；仅终态 APPROVE / REJECT / CANCEL 生效）。
     *
     * <p>与审批同事务执行：条件迁移保证并发 / 重复 / 过期回调只生效一次；
     * 审批通过后的业务写入失败会向外抛，让 BPM 审批一起回滚（申请保持 PENDING）。
     */
    void handleProcessStatus(String processInstanceId, String businessKey, Integer processStatus, String reason);

}
