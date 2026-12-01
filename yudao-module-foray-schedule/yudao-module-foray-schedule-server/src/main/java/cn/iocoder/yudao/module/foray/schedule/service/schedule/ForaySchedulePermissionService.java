package cn.iocoder.yudao.module.foray.schedule.service.schedule;

import cn.iocoder.yudao.module.foray.schedule.dal.dataobject.schedule.ForayScheduleDO;
import cn.iocoder.yudao.module.foray.schedule.enums.ForayParticipantRoleEnum;
import cn.iocoder.yudao.module.foray.schedule.dal.mysql.schedule.ForayScheduleParticipantMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_NO_READ_PERMISSION;
import static cn.iocoder.yudao.module.foray.schedule.enums.ErrorCodeConstants.SCHEDULE_NO_WRITE_PERMISSION;

/**
 * 日程资源级权限判定 —— 所有越权问题的唯一收口点。
 *
 * <p>规则（需求第 3 节）：
 * <table border="1">
 *   <caption>权限矩阵</caption>
 *   <tr><th>角色</th><th>读</th><th>写</th></tr>
 *   <tr><td>OWNER 负责人</td><td>✔</td><td>✔</td></tr>
 *   <tr><td>PARTICIPANT 参与人</td><td>✔</td><td>✘</td></tr>
 *   <tr><td>WATCHER 关注者</td><td>✘</td><td>✘</td></tr>
 *   <tr><td>超级管理员 / 租户管理员</td><td>✔</td><td>✔</td></tr>
 *   <tr><td>其他人</td><td>✘</td><td>✘</td></tr>
 * </table>
 *
 * <p>两个容易写错的地方：
 * <ol>
 *   <li><b>关注者不能读</b>：WATCHER 的语义是「不发提醒、不占可见范围」，不是「只读参与人」。
 *       把它当只读放进来，等于让任何人随便关注一个日程就能看内容——这就是越权；</li>
 *   <li><b>管理员判定不能只看角色码</b>：租户管理员有两种来源（内置角色码 + 分配的角色列表），
 *       这里统一走 {@link ForayScheduleAdminChecker}，避免某个入口漏判导致管理员反而改不了。</li>
 * </ol>
 *
 * @author foray
 */
@Service
@Slf4j
public class ForaySchedulePermissionService {

    @Resource
    private ForayScheduleParticipantMapper participantMapper;

    @Resource
    private ForayScheduleAdminChecker adminChecker;

    /**
     * 当前登录用户是否管理员（超级管理员或租户管理员）。
     */
    public boolean isAdmin() {
        return adminChecker.isCurrentUserAdmin();
    }

    /**
     * 取当前用户在某日程上的角色，没有参与记录返回 {@code null}。
     */
    public Integer getRole(Long scheduleId, Long userId) {
        if (scheduleId == null || userId == null) {
            return null;
        }
        return participantMapper.selectRole(scheduleId, userId);
    }

    /**
     * 是否可读：负责人 / 参与人 / 管理员。
     *
     * <p>注意 {@code ownerUserId} 这一列只是冗余展示字段，真正的负责人以参与人表的 OWNER 行为准；
     * 两者不一致时以参与人表为准（{@link #getRole}），冗余列只在参与人行为空时兜底。
     */
    public boolean canRead(ForayScheduleDO schedule, Long userId) {
        if (schedule == null) {
            return false;
        }
        if (isAdmin()) {
            return true;
        }
        Integer role = getRole(schedule.getId(), userId);
        if (role != null) {
            return ForayParticipantRoleEnum.isReadable(role);
        }
        // 兜底：参与人行缺失（历史数据 / 迁移未补全）时，用主表冗余的负责人列判断
        return userId != null && userId.equals(schedule.getOwnerUserId());
    }

    /**
     * 是否可写：负责人 / 管理员。参与人与关注者一律不可写。
     */
    public boolean canWrite(ForayScheduleDO schedule, Long userId) {
        if (schedule == null) {
            return false;
        }
        if (isAdmin()) {
            return true;
        }
        Integer role = getRole(schedule.getId(), userId);
        if (role != null) {
            return ForayParticipantRoleEnum.isWritable(role);
        }
        return userId != null && userId.equals(schedule.getOwnerUserId());
    }

    /**
     * 断言可读，否则抛 {@code SCHEDULE_NO_READ_PERMISSION}。
     */
    public void validateRead(ForayScheduleDO schedule, Long userId) {
        if (!canRead(schedule, userId)) {
            log.warn("[validateRead][用户({}) 尝试读取无权访问的日程({})]", userId, schedule == null ? null : schedule.getId());
            throw exception(SCHEDULE_NO_READ_PERMISSION);
        }
    }

    /**
     * 断言可写，否则抛 {@code SCHEDULE_NO_WRITE_PERMISSION}。
     */
    public void validateWrite(ForayScheduleDO schedule, Long userId) {
        if (!canWrite(schedule, userId)) {
            log.warn("[validateWrite][用户({}) 尝试修改无权操作的日程({})]", userId, schedule == null ? null : schedule.getId());
            throw exception(SCHEDULE_NO_WRITE_PERMISSION);
        }
    }

    /**
     * 一个日程都没有时不报错（空集合可能只是过滤条件过窄）。
     */
    public void validateReadAny(ForayScheduleDO sample, Long userId) {
        if (sample != null) {
            validateRead(sample, userId);
        }
    }

}