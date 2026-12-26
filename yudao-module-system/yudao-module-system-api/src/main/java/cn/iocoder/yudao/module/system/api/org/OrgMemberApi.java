package cn.iocoder.yudao.module.system.api.org;

import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberBriefDTO;
import cn.iocoder.yudao.module.system.api.org.dto.OrgMemberStatusRespDTO;

import java.util.Collection;
import java.util.List;

/**
 * 组织成员只读查询 API（OA-30/31 考勤热力图与日详情）。
 *
 * <p>只暴露当前事实与 JOIN/LEAVE 审计事件，不提供写操作，也不做操作者权限校验；
 * 调用方（考勤）负责数据范围与越权判断。</p>
 */
public interface OrgMemberApi {

    /**
     * 获得成员当前状态与入队/离队事件（按时间升序）。
     *
     * <p>用户不存在时 {@code userStatus} 与 {@code deptId} 为 null，{@code events} 仍按审计表返回。</p>
     *
     * @param userId 用户编号
     * @return 成员状态
     */
    OrgMemberStatusRespDTO getMemberStatus(Long userId);

    /**
     * 按范围列出成员。
     *
     * <p>{@code all=true} 时忽略 {@code deptIds}/{@code selfUserId}，返回全部成员（含停用）；
     * {@code all=false} 且 {@code deptIds} 非空时按当前部门过滤；
     * 否则仅返回 {@code selfUserId} 本人；参数不足时返回空集合，绝不退化为全量。</p>
     *
     * @param all       是否全量
     * @param deptIds   可见部门编号集合
     * @param selfUserId 本人编号（非全量且无部门范围时使用）
     * @return 成员列表（按部门、用户编号升序）
     */
    List<OrgMemberBriefDTO> listMembers(boolean all, Collection<Long> deptIds, Long selfUserId);

    /**
     * 获得单个成员的精简信息。
     *
     * @param userId 用户编号
     * @return 成员信息；不存在时返回 null
     */
    OrgMemberBriefDTO getMemberBrief(Long userId);

}
