package cn.iocoder.yudao.module.foray.attendance.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.foray.attendance.controller.admin.request.AttendanceRequestPageReqVO;
import cn.iocoder.yudao.module.foray.attendance.dal.dataobject.AttendanceRequestDO;
import cn.iocoder.yudao.module.foray.attendance.enums.AttendanceRequestStatusEnum;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 假勤申请 Mapper。
 *
 * <p>幂等、重提关联、状态机这些<b>业务判断</b>放在 Service 层；Mapper 只做条件查询与条件更新。
 * 所有状态迁移都用「WHERE status='PENDING' AND process_instance_id=?#{pid}」条件更新，
 * 让并发回调 / 撤回 / 重复事件自然 0 行更新，而不是靠先查后写。
 */
@Mapper
public interface AttendanceRequestMapper extends BaseMapperX<AttendanceRequestDO> {

    /**
     * 按用户 + 幂等键查申请（重放快速路径；并发由唯一键兜底）。
     */
    default AttendanceRequestDO selectByUserIdAndRequestKey(Long userId, String requestKey) {
        return selectOne(AttendanceRequestDO::getUserId, userId,
                AttendanceRequestDO::getRequestKey, requestKey);
    }

    /**
     * 按流程实例编号查申请（回调时反查业务主键）。
     */
    default AttendanceRequestDO selectByProcessInstanceId(String processInstanceId) {
        return selectOne(AttendanceRequestDO::getProcessInstanceId, processInstanceId);
    }

    /**
     * 按原申请编号查是否已经被重提过（唯一键 uq_original 的业务前置提示）。
     */
    default AttendanceRequestDO selectByOriginalId(Long originalId) {
        return selectOne(AttendanceRequestDO::getOriginalId, originalId);
    }

    /**
     * 取本人在某类型的审批中申请（撤销/重提前置检查用）。
     */
    default List<AttendanceRequestDO> selectListByUserIdAndTypeAndStatus(Long userId, String type, String status) {
        return selectList(new LambdaQueryWrapperX<AttendanceRequestDO>()
                .eq(AttendanceRequestDO::getUserId, userId)
                .eq(AttendanceRequestDO::getType, type)
                .eq(AttendanceRequestDO::getStatus, status));
    }

    /**
     * 取某用户某类型、punchTime 落在给定区间的全部申请（不按状态下滤），用于单日详情的补卡记录。
     */
    default List<AttendanceRequestDO> selectListByUserIdAndTypeAndPunchTimeRange(Long userId, String type,
                                                                                java.time.LocalDateTime fromInclusive,
                                                                                java.time.LocalDateTime toExclusive) {
        return selectList(new LambdaQueryWrapperX<AttendanceRequestDO>()
                .eq(AttendanceRequestDO::getUserId, userId)
                .eq(AttendanceRequestDO::getType, type)
                .ge(AttendanceRequestDO::getPunchTime, fromInclusive)
                .lt(AttendanceRequestDO::getPunchTime, toExclusive)
                .orderByAsc(AttendanceRequestDO::getId));
    }

    /**
     * 本人申请分页（强制按登录人过滤）。
     */
    default PageResult<AttendanceRequestDO> selectPageByUserId(Long userId, AttendanceRequestPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<AttendanceRequestDO>()
                .eq(AttendanceRequestDO::getUserId, userId)
                .eqIfPresent(AttendanceRequestDO::getType, reqVO.getType())
                .eqIfPresent(AttendanceRequestDO::getStatus, reqVO.getStatus())
                .orderByDesc(AttendanceRequestDO::getId));
    }

    /**
     * 回填 BPM 流程实例编号（仅当仍未回填时生效，防止并发覆盖）。
     */
    default int updateProcessInstanceId(Long id, String processInstanceId) {
        return update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AttendanceRequestDO>()
                .set(AttendanceRequestDO::getProcessInstanceId, processInstanceId)
                .eq(AttendanceRequestDO::getId, id)
                .isNull(AttendanceRequestDO::getProcessInstanceId));
    }

    /**
     * 审批中 → 终态的条件迁移（仅 PENDING 且流程实例号匹配时生效）。
     *
     * @return 影响行数；0 表示已被其他事件/撤回抢先处理（重复或过期回调，应直接忽略）
     */
    default int updateStatusIfPending(Long id, String processInstanceId, String newStatus,
                                      Long decisionUserId, String decisionReason) {
        return update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AttendanceRequestDO>()
                .set(AttendanceRequestDO::getStatus, newStatus)
                .set(AttendanceRequestDO::getDecisionUserId, decisionUserId)
                .set(AttendanceRequestDO::getDecisionReason, decisionReason)
                .eq(AttendanceRequestDO::getId, id)
                .eq(AttendanceRequestDO::getProcessInstanceId, processInstanceId)
                .eq(AttendanceRequestDO::getStatus, AttendanceRequestStatusEnum.PENDING.getStatus()));
    }

    /**
     * 按用户串行化「提交 / 撤回」的互斥锁：同一租户同一用户一行，INSERT ... ON DUPLICATE KEY UPDATE 取行锁，
     * 让「并发提交两个重叠请假」「撤回与重提赛跑」在数据库层排队，而不是各自查完都以为能写。
     * 与业务表同库同事务，事务结束锁自动释放。
     */
    @Insert("INSERT INTO foray_attendance_request_mutex(tenant_id,user_id) VALUES(#{tenant},#{user}) "
            + "ON DUPLICATE KEY UPDATE user_id=#{user}")
    void lockOwner(@Param("tenant") Long tenant, @Param("user") Long user);

}
