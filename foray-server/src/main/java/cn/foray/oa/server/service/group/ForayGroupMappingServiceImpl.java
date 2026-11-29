package cn.foray.oa.server.service.group;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import cn.foray.oa.module.core.group.ForayGroupMappingService;
import cn.foray.oa.module.core.group.ForayMenuCatalog;
import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.dept.DeptListReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.dept.DeptSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.post.PostSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.permission.vo.role.RoleSaveReqVO;
import cn.iocoder.yudao.module.system.enums.permission.RoleTypeEnum;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.DeptDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.PostDO;
import cn.iocoder.yudao.module.system.dal.mysql.dept.DeptMapper;
import cn.iocoder.yudao.module.system.dal.mysql.dept.PostMapper;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.RoleDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.dataobject.dept.UserPostDO;
import cn.iocoder.yudao.module.system.dal.mysql.dept.UserPostMapper;
import cn.iocoder.yudao.module.system.service.dept.DeptService;
import cn.iocoder.yudao.module.system.service.dept.PostService;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.permission.RoleService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 组口径的落库实现：把「机械/硬件/电控/算法/运营」五个组映射到 yudao 的部门与岗位。
 *
 * <p>为什么用「部门 + 岗位」两处落库：
 * 部门层级是 yudao 数据权限（{@code dataScope=DEPT_AND_CHILD_DEPT}）现成认得的，
 * 让组长的数据权限能直接复用框架能力；岗位则是「人可以同时属于多个组」的载体
 * （{@code system_user_post} 是多对多），队员跨组协作是真实需求。
 * 二者互相补位：部门承载「归属感与默认组」，岗位承载「多组身份」。
 *
 * <p>幂等：{@link #seed()} 每次调用先按名字查、查不到才建，可以安全重复执行，
 * 也可以在 `init-db.sh` 之后手动跑一次，不会产生重复部门/岗位。
 */
@Slf4j
@Service
public class ForayGroupMappingServiceImpl implements ForayGroupMappingService {

    /** 无登录上下文时的默认租户（yudao 官方 SQL 里默认租户就是 1）。 */
    private static final Long DEFAULT_TENANT_ID = 1L;

    @Resource
    private DeptService deptService;

    @Resource
    private PostService postService;

    @Resource
    private RoleService roleService;

    @Resource
    private AdminUserService adminUserService;

    @Resource
    private PermissionService permissionService;

    @Resource
    private UserPostMapper userPostMapper;

    @Resource
    private DeptMapper deptMapper;

    @Resource
    private PostMapper postMapper;

    /** 只读兜底用：口径判定是全局字典查询，绕开 ORM 层的租户/缓存条件。 */
    @Resource
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Override
    public SeedResult seed() {
        List<String> createdDepts = new ArrayList<>();
        List<String> createdPosts = new ArrayList<>();

        // 租户一致性（实测坑）：yudao 的 INSERT 会自动把当前租户写进 tenant_id，
        // 而查询侧带租户过滤。admin 登录时带着 tenant-id=1，若 seed 期间不同步切到 1，
        // 建出来的部门/岗位就落在 tenant_id=0，后续 admin 查不到、创建用户又会因为
        // deptId 指向别的租户而失败。这里把显式租户对齐成「当前登录租户」，
        // 无登录上下文（如启动期初始化）时用默认 1。
        Long currentTenant = TenantContextHolder.getTenantId();
        final Long tenantId = currentTenant == null ? DEFAULT_TENANT_ID : currentTenant;

        // 1. 根部门：Foray 战队，挂在 yudao 默认根（id=100，芋道源码）下
        DeptDO root = findDeptByName(ForayGroupEnum.DEPT_ROOT_NAME);
        Long rootId;
        if (root == null) {
            DeptSaveReqVO rootReq = buildDept(ForayGroupEnum.DEPT_ROOT_NAME, 0L, 1);
            rootId = withTenant(tenantId, () -> deptService.createDept(rootReq));
            fixTenantOfDept(rootId, tenantId);
            createdDepts.add(ForayGroupEnum.DEPT_ROOT_NAME);
        } else {
            rootId = root.getId();
        }

        // 2. 五个组部门 + 五个同口径岗位
        Map<ForayGroupEnum, Long> deptIds = new LinkedHashMap<>();
        Map<ForayGroupEnum, Long> postIds = new LinkedHashMap<>();
        int sort = 1;
        for (ForayGroupEnum group : ForayGroupEnum.list()) {
            DeptDO dept = findDeptByName(group.getDeptName());
            if (dept == null) {
                final Long parentIdFinal = rootId;
                final int sortFinal = sort;
                DeptSaveReqVO groupReq = buildDept(group.getDeptName(), parentIdFinal, sortFinal);
                Long createdDeptId = withTenant(tenantId, () -> deptService.createDept(groupReq));
                fixTenantOfDept(createdDeptId, tenantId);
                deptIds.put(group, createdDeptId);
                createdDepts.add(group.getDeptName());
            } else {
                deptIds.put(group, dept.getId());
            }
            PostDO post = findPostByCode(group.getPostCode());
            if (post == null) {
                Long createdPostId = withTenant(tenantId, () -> postService.createPost(buildPost(group)));
                fixTenantOfPost(createdPostId, tenantId);
                postIds.put(group, createdPostId);
                createdPosts.add(group.getPostCode());
            } else {
                postIds.put(group, post.getId());
            }
            sort++;
        }

        // 3. foray 角色（菜单口径）—— 与组正交：组决定「看哪块数据」，角色决定「看哪些菜单」
        // 「是否已存在」只认一次结果：yudao 的角色列表走 Cache，首次写入后同一进程内
        // 未必立刻可见，逐次比对会把刚建好的角色又判成不存在（实测第二次 seed 仍报 5 个新建）。
        // 因此先把已有角色快照成集合，本轮新建过的也记进快照，保证幂等判定只看一次事实。
        Set<String> existingRoleCodes = new HashSet<>();
        for (RoleDO role : roleService.getRoleList()) {
            existingRoleCodes.add(role.getCode());
        }
        List<String> createdRoles = new ArrayList<>();
        for (ForayRoleEnum roleEnum : ForayRoleEnum.listByLevel()) {
            if (!existingRoleCodes.contains(roleEnum.getSystemRoleCode())) {
                RoleSaveReqVO roleReq = new RoleSaveReqVO();
                roleReq.setName(roleEnum.getLabel());
                roleReq.setCode(roleEnum.getSystemRoleCode());
                roleReq.setSort(roleEnum.getLevel());
                roleReq.setStatus(CommonStatusEnum.ENABLE.getStatus());
                roleReq.setRemark("Foray 战队角色（菜单口径），由 foray 组口径初始化为幂等插入");
                roleService.createRole(roleReq, RoleTypeEnum.CUSTOM.getType());
                existingRoleCodes.add(roleEnum.getSystemRoleCode());
                createdRoles.add(roleEnum.getSystemRoleCode());
            }
        }

        log.info("[foray-group] 组口径初始化完成：根部门 {}，新建部门 {}，新建岗位 {}，新建角色 {}",
                rootId, createdDepts, createdPosts, createdRoles);
        return new SeedResult(rootId,
                new ArrayList<>(deptIds.values()),
                new ArrayList<>(postIds.values()),
                createdDepts, createdPosts, createdRoles);
    }

    @Override
    public ForayGroupEnum resolveGroupByDeptId(Long deptId) {
        if (deptId == null) {
            return null;
        }
        // 直接读表，不经 deptService.getDept()。实测（2026-11-29）：本工程 yudao.tenant.enable=false
        // 而 system_dept 是 TenantBaseDO，TenantLineInnerInterceptor 虽然注册了但不生效，
        // deptService 在部分上下文里对存在的部门行返回 null；而「这个人属于哪个组」是全局字典判定，
        // 与租户无关，用一条只读 SQL 最稳，也省掉了部门缓存的一致性问题。
        String deptName = jdbcTemplate.query(
                "SELECT name FROM system_dept WHERE id = ? AND deleted = 0",
                rs -> rs.next() ? rs.getString(1) : null, deptId);
        return ForayGroupEnum.ofName(deptName);
    }

    @Override
    public ForayGroupEnum resolveGroupByPostId(Long postId) {
        if (postId == null) {
            return null;
        }
        // 同 resolveGroupByDeptId：直接读表。system_post 继承 BaseDO（无 tenant_id），本来就是全局字典。
        String postCode = jdbcTemplate.query(
                "SELECT code FROM system_post WHERE id = ? AND deleted = 0",
                rs -> rs.next() ? rs.getString(1) : null, postId);
        return ForayGroupEnum.ofCode(postCode);
    }

    @Override
    public Set<ForayGroupEnum> getUserGroups(Long userId) {
        if (userId == null) {
            return EnumSet.noneOf(ForayGroupEnum.class);
        }
        // 整个解析过程强制「不忽略租户」：结论只是「这个人在哪个组」，与租户隔离无关；
        // 而 yudao 单租户表（system_post）、多租户表（system_dept）混用，
        // 一旦请求上下文的租户与数据行不一致，就会得到「人在机械组却查不到」的假阴性。
        // 实测坑（2026-11-29）：mec001 的 dept_id 指向 tenant_id=1 的机械部门，
        // 而请求上下文是 0，dept 查询被租户条件过滤掉 → 组解析成空集。
        return withTenantIgnore(() -> {
            Set<ForayGroupEnum> groups = EnumSet.noneOf(ForayGroupEnum.class);
            AdminUserDO user = adminUserService.getUser(userId);
            if (user == null) {
                return groups;
            }
            // 主组：部门名直接对应组名
            ForayGroupEnum byDept = resolveGroupByDeptId(user.getDeptId());
            if (byDept != null) {
                groups.add(byDept);
            }
            // 兼组：system_user_post 里岗位编码 foray-group-*
            for (UserPostDO userPost : userPostMapper.selectListByUserId(userId)) {
                ForayGroupEnum byPost = resolveGroupByPostId(userPost.getPostId());
                if (byPost != null) {
                    groups.add(byPost);
                }
            }
            return groups;
        });
    }

    @Override
    public ForayGroupMenuRespDTO getGroupMenus(Long userId) {
        Set<ForayGroupEnum> groups = getUserGroups(userId);
        ForayRoleEnum role = resolveRole(userId);
        // 站位管理员（yudao 的 super_admin）在 foray 口径里等同 ADMIN：他本来就是全站可见，
        // 若按「没持有 foray 角色 → MEMBER」降级，站长的侧栏反而比组长还窄。
        if (ForayRoleEnum.ADMIN != role && isSuperAdmin(userId)) {
            role = ForayRoleEnum.ADMIN;
        }
        return ForayMenuCatalog.toResp(userId, role, groups);
    }

    /**
     * 是否持有 yudao 的超级管理员角色。
     *
     * <p>直接复用 {@link RoleService#hasAnySuperAdmin(Collection)}，不自己比 {@code super_admin}
     * 字符串：超管角色编码与判定规则由 yudao 的 {@code RoleCodeEnum} 维护，跟着框架走才不会漂。
     */
    public boolean isSuperAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        Set<Long> roleIds = permissionService.getUserRoleIdListByUserId(userId);
        return roleIds != null && roleService.hasAnySuperAdmin(roleIds);
    }

    @Override
    public ForayGroupMenuRespDTO getGroupMenus(Set<ForayGroupEnum> groups, boolean admin) {
        ForayRoleEnum role = admin ? ForayRoleEnum.ADMIN : ForayRoleEnum.MEMBER;
        return ForayMenuCatalog.toResp(null, role, groups == null ? Set.of() : groups);
    }

    /**
     * 解析用户在 foray 口径下的角色：取他持有的、优先级最高的 foray 角色。
     *
     * <p>没有 foray 角色时降级为 MEMBER（能看本组业务），管理员另由
     * {@link ForayRoleEnum#ADMIN} 判断，避免「刚建号就什么都看不见」。
     */
    public ForayRoleEnum resolveRole(Long userId) {
        if (userId == null) {
            return ForayRoleEnum.GUEST;
        }
        Set<Long> roleIds = permissionService.getUserRoleIdListByUserId(userId);
        if (roleIds == null || roleIds.isEmpty()) {
            return ForayRoleEnum.MEMBER;
        }
        Collection<RoleDO> roles = roleService.getRoleList(roleIds);
        ForayRoleEnum best = null;
        for (RoleDO role : roles) {
            if (role == null || !CommonStatusEnum.ENABLE.getStatus().equals(role.getStatus())) {
                continue;
            }
            ForayRoleEnum candidate = ForayRoleEnum.ofSystemRoleCode(role.getCode());
            if (candidate != null && (best == null || candidate.getLevel() > best.getLevel())) {
                best = candidate;
            }
        }
        return best == null ? ForayRoleEnum.MEMBER : best;
    }

    /**
     * 在指定租户上下文里执行写操作，结束后恢复原上下文。
     *
     * <p>为什么不用 {@code @TenantIgnore} 了事：忽略租户只是跳过过滤，INSERT 写进去的
     * tenant_id 仍然是当前上下文的值（可能是 0），会出现「建出来却查不到」的脏数据。
     */
    private <T> T withTenant(Long tenantId, java.util.function.Supplier<T> action) {
        Long previous = TenantContextHolder.getTenantId();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            return action.get();
        } finally {
            TenantContextHolder.setIgnore(false);
            TenantContextHolder.setTenantId(previous);
        }
    }

    /**
     * 把刚建好的部门纠正到指定租户。
     *
     * <p>为什么需要这一步（2026-11-29 实测）：yudao 的 {@code DeptSaveReqVO} / {@code PostSaveReqVO}
     * 里都没有 tenantId 字段，{@code DeptService#createDept} 也不接收租户号；
     * 而 {@code TenantBaseDO.tenantId} 没有任何 MetaObjectHandler 负责填充 ——
     * 官方形态是靠 {@code TenantLineInnerInterceptor} 在 INSERT 时自动补上 tenant_id 列，
     * 本工程 {@code yudao.tenant.enable=false}，这个补列动作也就不存在，
     * 于是无论上下文设成几，落库都是 {@code tenant_id=0}。
     * <p>两个选择：(a) 打开 yudao 的租户拦截 → foray_* 业务表没有 tenant_id 列会直接报
     * Unknown column；(b) 在这里对「我们主动创建的这几行」做一次显式纠正 —— 选 (b)，
     * 影响面只限 seed 造出来的 6 个部门 + 5 个岗位，且幂等（重复执行只改同一批行）。
     */
    private void fixTenantOfDept(Long deptId, Long tenantId) {
        DeptDO update = new DeptDO();
        update.setId(deptId);
        update.setTenantId(tenantId);
        deptMapper.updateById(update);
    }

    /**
     * 岗位表 {@code system_post} 继承的是 {@code BaseDO} 而非 {@code TenantBaseDO}（源码核对），
     * 没有 tenant_id 列，因此不需要也无法纠正；岗位靠 code 前缀归属，天然跨租户可见。
     * 保留空实现是为了让 seed 的写法对称、可读。
     */
    private void fixTenantOfPost(Long postId, Long tenantId) {
        // no-op：见方法注释
    }

    /**
     * 在「忽略租户过滤」的上下文里执行只读解析，结束后恢复。
     *
     * <p>只用于口径计算（组、角色这类全局字典性质的判断），不用于业务数据查询：
     * 业务数据该受租户约束，字典口径不该。
     */
    private <T> T withTenantIgnore(java.util.function.Supplier<T> action) {
        Boolean previous = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            return action.get();
        } finally {
            TenantContextHolder.setIgnore(Boolean.TRUE.equals(previous));
        }
    }

    /**
     * 按名字查根部门（parent_id = 0）。
     *
     * <p>不用 {@code DeptMapper#selectByParentIdAndName(null, name)}：这个方法把 parentId 当条件传，
     * 传 null 时框架生成的是 {@code parent_id IS NULL}，而表里根部门的 parent_id 是 0，
     * 永远查不到（实测坑，2026-11-29）。这里显式按 0 查。
     */
    private DeptDO selectRootDeptByName(String name) {
        return deptMapper.selectOne(DeptDO::getParentId, 0L, DeptDO::getName, name);
    }

    private DeptDO findDeptByName(String name) {
        DeptDO found = selectRootDeptByName(name);
        if (found != null) {
            return found;
        }
        DeptListReqVO reqVO = new DeptListReqVO();
        reqVO.setName(name);
        List<DeptDO> list = deptService.getDeptList(reqVO);
        for (DeptDO dept : list) {
            if (name.equals(dept.getName())) {
                return dept;
            }
        }
        return null;
    }

    

    private PostDO findPostByCode(String code) {
        // 注意：不能调 postService.getPostList(null) —— 它在 ids 为空时直接返回空列表（源码核对），
        // 会把「岗位已存在」误判成「不存在」，于是每次 seed 都重复建一遍岗位。
        // 这里直接走 mapper 的 selectList(ids, statuses)，两个条件都为 null 时等价于全表。
        for (PostDO post : postMapper.selectList((Collection<Long>) null, (Collection<Integer>) null)) {
            if (code.equals(post.getCode())) {
                return post;
            }
        }
        return null;
    }

    private static DeptSaveReqVO buildDept(String name, Long parentId, int sort) {
        DeptSaveReqVO reqVO = new DeptSaveReqVO();
        reqVO.setName(name);
        reqVO.setParentId(parentId);
        reqVO.setSort(sort);
        reqVO.setStatus(CommonStatusEnum.ENABLE.getStatus());
        return reqVO;
    }

    private static PostSaveReqVO buildPost(ForayGroupEnum group) {
        PostSaveReqVO reqVO = new PostSaveReqVO();
        reqVO.setName(group.getDeptName());
        reqVO.setCode(group.getPostCode());
        reqVO.setSort(group.getSort());
        reqVO.setStatus(CommonStatusEnum.ENABLE.getStatus());
        reqVO.setRemark("Foray 战队组别（" + group.getCode() + "），与同名部门一一对应");
        return reqVO;
    }

    /**
     * 给用户绑定组岗位（多对多），用于通讯录一次性拉取时落组。
     */
    public void bindUserToGroup(Long userId, ForayGroupEnum group) {
        PostDO post = findPostByCode(group.getPostCode());
        if (post == null) {
            throw new IllegalStateException("组岗位不存在，请先调用 seed()：" + group.getPostCode());
        }
        Set<Long> existing = new HashSet<>();
        for (UserPostDO userPost : userPostMapper.selectListByUserId(userId)) {
            existing.add(userPost.getPostId());
        }
        if (existing.contains(post.getId())) {
            return;
        }
        UserPostDO userPost = new UserPostDO();
        userPost.setUserId(userId);
        userPost.setPostId(post.getId());
        userPostMapper.insert(userPost);
    }

}