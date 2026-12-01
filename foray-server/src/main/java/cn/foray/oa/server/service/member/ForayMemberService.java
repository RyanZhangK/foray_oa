package cn.foray.oa.server.service.member;

import cn.foray.oa.server.controller.admin.member.vo.ForayMemberRespVO;

import java.util.List;

/**
 * Foray 成员目录。
 *
 * <p>存在的理由：前端四处（日程接收范围预览、采购申请人下拉、考勤人名、管理中心组织）
 * 都需要「按组列人」，而 yudao 自带的 {@code /system/user/simple-list} 是
 * <b>全库</b>用户列表、且不受 foray 的组可见性约束——直接给前端用等于把全队名单
 * （含离职、含其它组）交给任何登录用户。所以这里收一个受数据权限约束的窄接口。
 */
public interface ForayMemberService {

    /**
     * 按组查成员。
     *
     * <p>可见范围以调用者的 <b>可见组</b> 为界：
     * <ul>
     *   <li>{@code deptIds} 省略 / 为空 → 返回调用者可见的<b>全部</b>组；</li>
     *   <li>{@code deptIds} 指定 → 与可见组取交集，<b>越界的组直接剔除</b>，不报错；</li>
     *   <li>交集为空 → 返回空列表（前端下拉自然为空，不会因为一个越界组就整页报错）。</li>
     * </ul>
     * 只返回启用（{@code status = 0}）且 {@code dept_id} 落在这几个组里的人。
     *
     * @param operatorId 调用者用户编号
     * @param deptIds    请求的组部门编号，可为 {@code null}
     * @return 按 deptId、nickname 升序排好的成员列表
     */
    List<ForayMemberRespVO> listMembers(Long operatorId, List<Long> deptIds);

}