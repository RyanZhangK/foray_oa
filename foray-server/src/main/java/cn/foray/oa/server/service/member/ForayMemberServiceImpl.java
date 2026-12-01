package cn.foray.oa.server.service.member;

import cn.foray.oa.server.controller.admin.member.vo.ForayMemberRespVO;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 成员目录实现。
 *
 * <p>实现要点只有两条：**可见组是硬边界**、**越界是剔除不是报错**。
 * 前者复用 {@link ForayDataScopeHelper#viewableDeptIds}——它已经把
 * 「站长 / 维护员看全部组」「组员只看本组」「没有组的人看空」三种情况收敛成一个集合，
 * 这里不再自己判断角色，避免和考勤 / 采购的可见性口径分叉。
 */
@Slf4j
@Service
public class ForayMemberServiceImpl implements ForayMemberService {

    /** yudao 账号状态：0 启用。本接口只列启用的人。 */
    private static final Integer STATUS_ENABLE = 0;

    @Resource
    private ForayDataScopeHelper dataScopeHelper;

    @Resource
    private AdminUserService adminUserService;

    @Resource
    private DeptService deptService;

    @Override
    public List<ForayMemberRespVO> listMembers(Long operatorId, List<Long> deptIds) {
        ForayDataScopeHelper.DataScope scope = dataScopeHelper.resolve(operatorId);
        Set<Long> viewable = dataScopeHelper.viewableDeptIds(scope);
        if (viewable == null || viewable.isEmpty()) {
            // 没有任何可见组（例如还没被分组的账号）：返回空列表而不是报错。
            // 报错会让「下拉框」变成一整块红色提示，而这里的事实是「你还没有组」。
            return List.of();
        }
        List<Long> targets = resolveTargetDepts(deptIds, viewable);
        if (targets.isEmpty()) {
            // 请求的组全都在可见范围之外：同样返回空，越界就剔除。
            return List.of();
        }
        List<AdminUserDO> users = adminUserService.getUserListByDeptIds(targets);
        if (users == null || users.isEmpty()) {
            return List.of();
        }
        Map<Long, String> deptNames = loadDeptNames(targets);
        Set<Long> targetSet = new LinkedHashSet<>(targets);
        List<ForayMemberRespVO> result = new ArrayList<>(users.size());
        for (AdminUserDO user : users) {
            if (user == null || user.getId() == null) {
                continue;
            }
            if (!STATUS_ENABLE.equals(user.getStatus())) {
                continue;
            }
            Long deptId = user.getDeptId();
            // getUserListByDeptIds 本身已按部门过滤，这里再挡一次：
            // 有些人 dept_id 指向已删除部门，不该出现在任何组的下拉里。
            if (deptId == null || !targetSet.contains(deptId)) {
                continue;
            }
            ForayMemberRespVO vo = new ForayMemberRespVO();
            vo.setUserId(user.getId());
            vo.setNickname(user.getNickname());
            vo.setUsername(user.getUsername());
            vo.setDeptId(deptId);
            vo.setDeptName(deptNames.get(deptId));
            vo.setStatus(user.getStatus());
            result.add(vo);
        }
        result.sort(Comparator.comparing(ForayMemberRespVO::getDeptId)
                .thenComparing(ForayMemberRespVO::getNickname, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ForayMemberRespVO::getUserId));
        return result;
    }

    /**
     * 请求的组与可见组取交集；请求为空则取全部可见组。
     *
     * <p>保留请求顺序（先按前端给的顺序，再按可见组顺序兜底）：前端把「本组」排在第一位时，
     * 下拉的首项就该是本组，而不是被这里重排成部门编号升序。
     */
    private List<Long> resolveTargetDepts(List<Long> requested, Set<Long> viewable) {
        if (requested == null || requested.isEmpty()) {
            return new ArrayList<>(viewable);
        }
        Set<Long> ordered = new LinkedHashSet<>();
        for (Long deptId : requested) {
            if (deptId != null && viewable.contains(deptId)) {
                ordered.add(deptId);
            }
        }
        return new ArrayList<>(ordered);
    }

    /**
     * 批量取组名。查不到（部门已删）时留空，不拿占位串糊前端。
     */
    private Map<Long, String> loadDeptNames(List<Long> deptIds) {
        Map<Long, String> names = new HashMap<>();
        List<DeptDO> depts = deptService.getDeptList(deptIds);
        if (depts == null) {
            return names;
        }
        for (DeptDO dept : depts) {
            if (dept != null && dept.getId() != null) {
                names.put(dept.getId(), dept.getName());
            }
        }
        return names;
    }

}