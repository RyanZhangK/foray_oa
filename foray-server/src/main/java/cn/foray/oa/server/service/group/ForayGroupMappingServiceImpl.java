package cn.foray.oa.server.service.group;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import cn.foray.oa.module.core.group.ForayGroupMappingService;
import cn.foray.oa.module.core.group.ForayMenuCatalog;
import cn.foray.oa.module.core.group.ForayRoleEnum;
import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;
import cn.foray.oa.server.framework.bpm.ForayProcessDeployer;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.dept.DeptListReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.dept.DeptSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.dept.vo.post.PostSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.permission.vo.menu.MenuSaveVO;
import cn.iocoder.yudao.module.system.controller.admin.permission.vo.role.RoleSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.permission.MenuDO;
import cn.iocoder.yudao.module.system.enums.permission.MenuTypeEnum;
import cn.iocoder.yudao.module.system.enums.permission.RoleTypeEnum;
import cn.iocoder.yudao.module.system.service.permission.MenuService;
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
import java.util.Collections;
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

    @Resource
    private MenuService menuService;

    /**
     * seed 收尾时补跑一次 BPM 流程部署。
     *
     * <p>为什么放在这里：流程部署的 BPMN 里写着 {@code ${forayRoleId:foray_leader}}，
     * 角色没建出来之前换不掉占位符，Flowable 会把它当数字解析直接抛
     * {@code NumberFormatException}（阶段 6 空库首次部署实测）。启动期只能跳过，
     * 由 seed 完成之后补一次，运维就不必记住「seed 完还要重启一遍」。
     */
    @Resource
    private ForayProcessDeployer processDeployer;

    /**
     * foray 业务权限码：目录 → 功能 → 按钮，三段式与左侧菜单编号同构。
     *
     * <p>为什么要落进 system_menu：yudao 的 {@code @PreAuthorize("@ss.hasPermission(...)")}
     * 走的是 {@code system_menu.permission} + {@code system_role_menu} 授权，
     * 权限码不存在时非超管账号在进入 Service 之前就被 403 拦掉——
     * 也就是 service 层的数据权限再正确也执行不到（实测踩过：mec001/alg001 全部 403）。
     */
    private record ForayMenuSpec(String name, String permission, int type, String path, int sort) {}

    /** 顶级目录：foray 业务权限的挂载点（type=1，path 只作标识，不参与前端路由）。 */
    private static final ForayMenuSpec FORAY_MENU_ROOT =
            new ForayMenuSpec("Foray 业务", "", 1, "foray", 90);

    /**
     * yudao 原生 BPM 待办/审批权限码。
     *
     * <p>为什么必须补：阶段 2 的验收与采购批复改成走 Flowable 之后，组长处理待办要调
     * {@code /admin-api/bpm/task/todo-page} 与 {@code /admin-api/bpm/task/approve}，
     * 这两个端点的 {@code @PreAuthorize} 要的是 <b>yudao 自己的</b> {@code bpm:task:query} /
     * {@code bpm:task:update}，不是 foray 的 {@code foray:task:accept}。只给 foray 权限码时，
     * 流程实例起来了、待办也分配给了组长，但组长一点进去就是 403「没有该操作权限」。
     *
     * <p>这两个码在官方 {@code sql/mysql/ruoyi-vue-pro.sql} 里已经作为按钮菜单存在
     * （实测 id=179 「流程任务的查询」、id=180 「流程任务的更新」，挂在 id=166「待办任务」下），
     * 所以这里<b>不新建菜单</b>，只按 permission 查出来挂到角色上——权限码语义与来源都以官方为准。
     */
    private static final List<String> BPM_TASK_PERMISSIONS =
            List.of("bpm:task:query", "bpm:task:update");

    /** 二级目录 + 三级按钮：功能名 → 动作列表。 */
    private static final Map<String, String[]> FORAY_MENU_ACTIONS = new LinkedHashMap<>();

    static {
        FORAY_MENU_ACTIONS.put("项目管理", new String[]{"query:查询", "create:新增", "update:修改", "delete:删除"});
        FORAY_MENU_ACTIONS.put("事项管理", new String[]{"query:查询", "create:新增", "update:修改", "delete:删除", "accept:验收"});
        FORAY_MENU_ACTIONS.put("里程碑管理", new String[]{"query:查询", "create:新增", "update:修改", "delete:删除"});
        // publish 单列：组织类日程一旦发出去会推给整组人，跟「给自己记一条」不是同一件事
        FORAY_MENU_ACTIONS.put("日程管理", new String[]{"query:查询", "create:新增", "update:修改", "delete:删除", "publish:发布"});
        // 采购的 approve 是 stage 2 唯一的「业务审批」动作，权限面必须单独一个码，
        // 不能靠 update 兜着——否则维护员能顺手把组长批复也改掉（leader_approval 是唯一受限列）
        // invoice 单列：发票是报销凭据，能录采购申请不等于能替别人补票据
        FORAY_MENU_ACTIONS.put("物资采购", new String[]{"query:查询", "create:新增", "update:修改", "delete:删除", "approve:批复", "invoice:发票"});
        // 考勤的权限面按「动作」切而不是按「能不能写」切：签到只关自己，
        // 但代录请假和看本组是两种不同授权，合成一个 query/write 会让队员顺手看到全组
        // rank 单列：排行榜会横向比较同组工时，口径与可见范围单独把关（服务端只按可见组统计）
        FORAY_MENU_ACTIONS.put("考勤管理", new String[]{"punch:签到签退", "query:查询",
                "leave:请假录入", "team:按组查看", "rank:排行"});
        // 值日表是全队公共配置：读全队可读，写只给站长与维护员（见 isActionAllowed）
        FORAY_MENU_ACTIONS.put("值日表", new String[]{"query:查询", "write:维护"});
        // 迁移运维台：数据质量清单 + 迁移报告 + 切流台账。只授给站长与维护员（见 isActionAllowed），
        // 因为它会暴露旧数据的人员待确认清单与金额差异，属于运维视角，
        // 不能和「队员也能看的业务数据」混在同一个权限里。
        // write 单独成码的理由：切流会真改「谁还能用旧门户」，是写操作，不能拿 query（读）码去放行。
        FORAY_MENU_ACTIONS.put("迁移运维", new String[]{"query:查询", "write:维护台账", "resolve:签认"});
        // 管理中心五个分区各自成码：组织与成员会动别人的账号，审批配置会改谁能批，审计会读全队操作，
        // 合成一个 admin 码等于把「能看审计」和「能批量改角色」绑在一起
        FORAY_MENU_ACTIONS.put("管理中心", new String[]{"org:组织与成员", "role:角色与权限",
                "approval:审批配置", "notice:通知发布", "audit:操作审计"});
        // 成员目录：日程接收范围预览、采购申请人下拉、考勤人名、管理中心组织四处共用，
        // 单独成码是因为它会把「本组有谁」一次性列出来，不能挂在别的业务码上顺带放行
        FORAY_MENU_ACTIONS.put("成员目录", new String[]{"query:查询"});
        // 个性化偏好：只影响自己的界面，读写都只允许落在本人那一行（服务层按登录用户过滤）
        FORAY_MENU_ACTIONS.put("偏好设置", new String[]{"query:查询", "update:修改"});
    }

    /** 「迁移运维」功能名：权限面只给站长与维护员。 */
    private static final String MIGRATION_FEATURE = "迁移运维";

    /** 「偏好设置」功能名：只落本人那一行，写权限不随角色收窄。 */
    private static final String PREFERENCE_FEATURE = "偏好设置";

    /** 「管理中心」功能名：通知发布与操作审计含写操作，只给站长。 */
    private static final String ADMIN_FEATURE = "管理中心";

    /**
     * 管理中心的只读分区。
     *
     * <p>`notice`（发全队通知）与 `audit`（含快照恢复）都是写操作，不进这张表——
     * 界面上这两个页签对非站长本来就不显示，权限码层必须一致，否则组长能用 API 绕过去。
     */
    private static final Set<String> ADMIN_READ_ACTIONS = Set.of("org", "role", "approval");

    /** 功能名 → （yudao 菜单 path 用的英文段）。 */
    private static final Map<String, String> FORAY_MENU_KEYS = new LinkedHashMap<>();

    /** 上面那张表的反查表，授权时按 path 段找回功能名。 */
    private static final Map<String, String> FEATURE_NAME_BY_KEY = new LinkedHashMap<>();

    static {
        FORAY_MENU_KEYS.put("项目管理", "project");
        FORAY_MENU_KEYS.put("事项管理", "task");
        FORAY_MENU_KEYS.put("里程碑管理", "milestone");
        FORAY_MENU_KEYS.put("日程管理", "schedule");
        FORAY_MENU_KEYS.put("物资采购", "procurement");
        FORAY_MENU_KEYS.put("考勤管理", "attendance");
        FORAY_MENU_KEYS.put("值日表", "duty");
        FORAY_MENU_KEYS.put("迁移运维", "migration");
        FORAY_MENU_KEYS.put("管理中心", "admin");
        FORAY_MENU_KEYS.put("成员目录", "member");
        FORAY_MENU_KEYS.put("偏好设置", "preference");
        FORAY_MENU_KEYS.forEach((name, key) -> FEATURE_NAME_BY_KEY.put(key, name));
    }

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
                deptIds.put(group, createdDeptId);
                createdDepts.add(group.getDeptName());
            } else {
                deptIds.put(group, dept.getId());
            }
            PostDO post = findPostByCode(group.getPostCode());
            if (post == null) {
                Long createdPostId = withTenant(tenantId, () -> postService.createPost(buildPost(group)));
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

        // 4. 业务权限码（菜单 + 授权）—— 必须在角色建好之后，否则没有 roleId 可挂
        List<String> grantedPermissions = seedMenusAndGrants();

        // 5. 角色刚建好，补跑一次 BPM 流程部署
        //    启动期 ForayProcessDeployer 会因为「角色还不存在」整批跳过（BPMN 里的候选参数占位符换不掉），
        //    空库首次部署必然走到那条分支。seed 完成后这里补上，运维就不用再手动重启一遍。
        try {
            processDeployer.deployNow();
        } catch (RuntimeException ex) {
            // 部署失败不该回滚 seed（部门/角色/菜单已经建好），但必须留下能直接定位的日志。
            log.error("[foray-group] seed 后补部署 BPM 流程失败：{}", ex.getMessage(), ex);
        }

        log.info("[foray-group] 组口径初始化完成：根部门 {}，新建部门 {}，新建岗位 {}，新建角色 {}，授权 {}",
                rootId, createdDepts, createdPosts, createdRoles, grantedPermissions);
        return new SeedResult(rootId,
                new ArrayList<>(deptIds.values()),
                new ArrayList<>(postIds.values()),
                createdDepts, createdPosts, createdRoles);
    }

    /**
     * 幂等地把 foray 业务权限码写进 system_menu 并挂到五个 foray 角色上。
     *
     * <p>幂等键是 {@code (type, parentId, name)} 而不是 permission 字符串：实测官方 SQL 里
     * 同一个 permission（如 {@code bpm:task:query}）会挂在多个菜单上，拿权限码去重会漏判。
     *
     * <p>授权矩阵跟 {@code ForayRoleEnum} 的分层一致：ADMIN 全给；LEADER / MAINTAINER 给读写
     * （不含删除）；MEMBER 只给查询；GUEST 只给查询日程（与侧栏 GUEST_MENUS 同口径）。
     */
    private List<String> seedMenusAndGrants() {
        List<MenuDO> existing = withTenantIgnore(menuService::getMenuList);

        // 1. 目录（type=1）：本地没有「Foray 业务」就建一个，有就复用
        Long rootMenuId = findMenuId(existing, MenuTypeEnum.DIR.getType(), 0L, FORAY_MENU_ROOT.name());
        if (rootMenuId == null) {
            rootMenuId = withTenantIgnore(() -> menuService.createMenu(buildMenu(FORAY_MENU_ROOT, 0L)));
            rememberMenu(existing, rootMenuId, FORAY_MENU_ROOT, 0L);
        }

        // 2. 功能目录（type=2）+ 按钮（type=3）
        // featureMenus: featureKey -> featureMenuId；actionMenus: featureKey -> (action -> menuId)
        Map<String, Long> featureMenus = new LinkedHashMap<>();
        Map<String, Map<String, Long>> actionMenus = new LinkedHashMap<>();
        int featureSort = 1;
        for (Map.Entry<String, String[]> entry : FORAY_MENU_ACTIONS.entrySet()) {
            String featureName = entry.getKey();
            final String featureKey = FORAY_MENU_KEYS.get(featureName);
            // 建菜单与查重必须用同一个 name 字符串，否则第二次 seed 会判「不存在」而重复建，
            // 被 yudao 的「已经存在该名字的菜单」挡回来（实测踩过）。
            ForayMenuSpec featureSpec = new ForayMenuSpec(featureName, "",
                    MenuTypeEnum.MENU.getType(), featureKey, featureSort);
            Long featureMenuId = findMenuId(existing, MenuTypeEnum.MENU.getType(), rootMenuId,
                    featureName, "Foray " + featureName);
            final Long rootMenuIdFinal = rootMenuId;
            if (featureMenuId == null) {
                featureMenuId = withTenantIgnore(() -> menuService.createMenu(
                        buildMenu(featureSpec, rootMenuIdFinal)));
                rememberMenu(existing, featureMenuId, featureSpec, rootMenuIdFinal);
            }
            featureMenus.put(featureKey, featureMenuId);

            Map<String, Long> actions = new LinkedHashMap<>();
            int actionSort = 1;
            for (String raw : entry.getValue()) {
                String[] pair = raw.split(":");
                String action = pair[0];
                String label = pair[1];
                String permission = "foray:" + featureKey + ":" + action;
                ForayMenuSpec btnSpec = new ForayMenuSpec(label, permission,
                        MenuTypeEnum.BUTTON.getType(), "", actionSort);
                Long parentFinal = featureMenuId;
                Long menuId = findMenuId(existing, MenuTypeEnum.BUTTON.getType(), parentFinal, label);
                if (menuId == null) {
                    menuId = withTenantIgnore(() -> menuService.createMenu(
                            buildMenu(btnSpec, parentFinal)));
                    rememberMenu(existing, menuId, btnSpec, parentFinal);
                }
                actions.put(action, menuId);
                actionSort++;
            }
            actionMenus.put(featureKey, actions);
            featureSort++;
        }

        // 2.1 本轮由本服务管理的菜单编号集合：授权时只在这个集合内做「回收」，
        //     免得把 yudao 原生菜单（可能有别的授权来源）一起清掉。
        Set<Long> managedMenuIds = new HashSet<>();
        managedMenuIds.add(rootMenuId);
        featureMenus.values().forEach(managedMenuIds::add);
        actionMenus.values().forEach(actions -> managedMenuIds.addAll(actions.values()));
        Set<Long> bpmMenuIds = findMenuIdsByPermissions(existing);
        managedMenuIds.addAll(bpmMenuIds);

        // 3. 授权：按角色分层给菜单
        List<String> grantedPermissions = new ArrayList<>();
        for (ForayRoleEnum roleEnum : ForayRoleEnum.listByLevel()) {
            Set<Long> menuIds = new HashSet<>();
            // 目录本身必须给，否则前端看不到分组
            menuIds.add(rootMenuId);
            for (Map.Entry<String, Long> feature : featureMenus.entrySet()) {
                String featureKey = feature.getKey();
                // GUEST 只给日程（与侧栏 GUEST_MENUS 同口径）。
                // 采购不在 GUEST_MENUS 里（访客看不到金额），这里也必须一致，否则会出现
                // 「菜单里没这一项、接口却放行」的错位
                if (roleEnum == ForayRoleEnum.GUEST && !"schedule".equals(featureKey)
                        && !"attendance".equals(featureKey)) {
                    continue;
                }
                // 值日表对访客不给：它带人员姓名与排班，属于队内信息（侧栏 GUEST_MENUS 也没有这一项）
                if (roleEnum == ForayRoleEnum.GUEST && "duty".equals(featureKey)) {
                    continue;
                }
                menuIds.add(feature.getValue());
                // 动作的准入要按「功能」判（迁移运维只给维护员），而 featureMenus 的 key
                // 是英文 path 段，取不到中文功能名，所以按 path 段反查一次
                String grantedName = FEATURE_NAME_BY_KEY.get(featureKey);
                for (Map.Entry<String, Long> action : actionMenus.get(featureKey).entrySet()) {
                    if (isActionAllowed(roleEnum, grantedName, action.getKey())) {
                        menuIds.add(action.getValue());
                    }
                }
            }
            Long roleId = findRoleIdByCode(roleEnum.getSystemRoleCode());
            if (roleId == null) {
                continue;
            }
            // 4. 再补 yudao 原生的 BPM 待办/审批权限码：只有能点「待办」的角色才需要。
            //    判断口径跟 canApproveProcurement 一致 —— MEMBER/GUEST 进不了审批环节，
            //    给了也只是让侧栏多一个点进去就 403 的空壳。
            if (roleEnum.canApproveProcurement() || roleEnum == ForayRoleEnum.ADMIN) {
                menuIds.addAll(bpmMenuIds);
            }
            final Long roleIdFinal = roleId;
            final Set<Long> menuIdsFinal = menuIds;
            // 授权必须在「当前租户」的上下文里执行，而不是 ignore 里：yudao 的 INSERT 靠
            // TenantContextHolder 自动补 tenant_id，ignore 时插入的是 tenant 0 的行；
            // 权限判定读的却是当前租户的行，tenant 0 的授权等于没授（实测踩过：表里 8 条，接口仍 403）
            assignRoleMenusKeepingExisting(roleIdFinal, menuIdsFinal, managedMenuIds);
            grantedPermissions.add(roleEnum.getSystemRoleCode() + "=" + menuIdsFinal.size());
        }
        return grantedPermissions;
    }

    /**
     * 给角色授权：补齐本轮该给的，并回收<b>本服务管理的菜单</b>里已经不该给的。
     *
     * <p>为什么不能只调 {@code permissionService.assignRoleMenu(roleId, menuIds)}：
     * 它是「全量覆盖」语义——{@code system_role_menu} 里那些不在 {@code menuIds} 中的行会被删掉。
     * 实测事故（2026-11-30）：新增「考勤管理 / 值日表」后跑 seed，五个 foray 角色原有的
     * 业务按钮授权被清空，组长点签到直接 403。
     *
     * <p>为什么又要回收：只增不减时，权限一旦授出去就再也收不回来——2026-12-01 把
     * 「管理中心」的通知发布与操作审计收敛为站长专属，重跑 seed 后组长仍然能调
     * {@code /foray/notice/publish}（老的 {@code system_role_menu} 行还在）。
     * 所以回收范围限定在 {@code managed}（本服务建的根菜单 / 功能目录 / 按钮 / BPM 按钮），
     * 既不整表覆盖，也不碰 yudao 原生菜单。
     */
    private void assignRoleMenusKeepingExisting(Long roleId, Set<Long> menuIds, Set<Long> managed) {
        Set<Long> merged = new HashSet<>(permissionService.getRoleMenuListByRoleId(Collections.singletonList(roleId)));
        merged.removeIf(menuId -> managed.contains(menuId) && !menuIds.contains(menuId));
        merged.addAll(menuIds);
        // 必须显式带上租户编号：本方法在 TenantContextHolder 被 withTenantIgnore 清空的上下文里执行，
        // 此时 yudao 的 TenantBaseDO 不会自动填 tenant_id，插入出来的行是 tenant_id = 0。
        // 而权限判定读的是「当前租户」下的行，tenant 0 的授权等于没有——实测踩过：
        // 授权表里明明有 8 条，组长仍然 403「没有该操作权限」。
        permissionService.assignRoleMenu(roleId, merged);
    }

    /**
     * 按权限码找出官方 BPM 按钮菜单的编号。
     *
     * <p>前提是 {@code existing} 里含官方菜单（{@code withTenantIgnore(menuService::getMenuList)}
     * 会带上全部启停状态与租户忽略）。找不到就跳过而不是抛错：本地库若还没导入官方 SQL 的
     * 菜单数据，seed 不应因此整体失败——先让 foray 自己的菜单建起来，BPM 待办留待补齐菜单后再 seed。
     */
    private static Set<Long> findMenuIdsByPermissions(List<MenuDO> existing) {
        Set<Long> menuIds = new HashSet<>();
        for (MenuDO menu : existing) {
            if (menu == null || menu.getPermission() == null) {
                continue;
            }
            if (BPM_TASK_PERMISSIONS.contains(menu.getPermission())) {
                menuIds.add(menu.getId());
            }
        }
        return menuIds;
    }

    private static boolean isActionAllowed(ForayRoleEnum roleEnum, String featureName, String action) {
        if (roleEnum == ForayRoleEnum.ADMIN) {
            return true;
        }
        // 偏好设置只落本人那一行，不属于业务写权限：队员也必须能改自己的界面偏好
        if (PREFERENCE_FEATURE.equals(featureName)) {
            return true;
        }
        // 值日表的写只给维护员与站长：它是全队公共配置，组长改它等于改别人的排班
        if ("write".equals(action) && roleEnum != ForayRoleEnum.MAINTAINER) {
            return false;
        }
        // 迁移运维台只给站长与维护员：组长同样是「业务执行者」，
        // 让他看全队的金额差异与人员待确认清单既没有职责依据，也会让清单变成公共阅读物
        if (MIGRATION_FEATURE.equals(featureName) && roleEnum != ForayRoleEnum.MAINTAINER) {
            return false;
        }
        // 管理中心：站长全权；组长与维护员只能看组织 / 角色 / 审批三个只读分区
        if (ADMIN_FEATURE.equals(featureName)) {
            return ADMIN_READ_ACTIONS.contains(action);
        }
        if (roleEnum == ForayRoleEnum.GUEST) {
            return "query".equals(action);
        }
        // 考勤按组查看与请假代录是审批层级的能力，队员只给打卡、看自己、录自己的假
        if (("team".equals(action) || "leave".equals(action)) && roleEnum == ForayRoleEnum.MEMBER) {
            return false;
        }
        if (roleEnum == ForayRoleEnum.MEMBER) {
            // 队员能打卡、看自己的周视图与请假，也能录采购申请（这是旧门户的实际工作流），
            // 但批复与跨组查看仍只有审批角色能点
            return "query".equals(action) || "create".equals(action)
                    || "punch".equals(action) || "rank".equals(action);
        }
        // LEADER / MAINTAINER：读写；MAINTAINER 不含批复（canApproveProcurement 的分界在 LEADER）
        if ("approve".equals(action)) {
            return roleEnum.canApproveProcurement();
        }
        // 删除按阶段 0 对照表 §2.8.2 的口径给到「组长 / 维护者」，
        // 不是「只有 ADMIN」：旧门户里组长本来就能删自己组的记录，
        // 收窄到 ADMIN 会让组长建错一条就再也删不掉（权限码层 403，接口层却没拦）。
        // 组维度的隔离仍由服务层的数据权限负责——组长只能删本组的行。
        return true;
    }

    private Long findRoleIdByCode(String code) {
        for (RoleDO role : roleService.getRoleList()) {
            if (role != null && code.equals(role.getCode())) {
                return role.getId();
            }
        }
        return null;
    }

    private static Long findMenuId(List<MenuDO> existing, Integer type, Long parentId, String name) {
        return findMenuId(existing, type, parentId, name, null);
    }

    /**
     * 把刚建好的菜单回填进本轮快照。
     *
     * <p>不回填的话，同一批次内后建的菜单仍查不到前一个刚建的（快照是建批次开始时的），
     * 一旦两处名字撞上就会重复插入，被 yudao 的「已经存在该名字的菜单」挡回来。
     * 角色幂等已经用「一次性快照 + 建后回填」修过一次同类问题，这里保持一致。
     */
    private static void rememberMenu(List<MenuDO> existing, Long menuId, ForayMenuSpec spec, Long parentId) {
        if (menuId == null) {
            return;
        }
        existing.add(new MenuDO().setId(menuId)
                .setName(spec.name())
                .setType(spec.type())
                .setParentId(parentId));
    }

    /**
     * 按 (type, parentId, name) 查菜单；{@code legacyName} 用于兼容早期用过的旧名。
     *
     * <p>拿 permission 字符串当幂等键是不可行的：官方 SQL 里同一个 permission 会挂在多个
     * 菜单上（实测 {@code bpm:task:query} 挂了 2 个），所以只能按「位置 + 名字」认。
     */
    private static Long findMenuId(List<MenuDO> existing, Integer type, Long parentId,
                                   String name, String legacyName) {
        for (MenuDO menu : existing) {
            if (!type.equals(menu.getType()) || !parentId.equals(menu.getParentId())) {
                continue;
            }
            if (name.equals(menu.getName())
                    || (legacyName != null && legacyName.equals(menu.getName()))) {
                return menu.getId();
            }
        }
        return null;
    }

    private static MenuSaveVO buildMenu(ForayMenuSpec spec, Long parentId) {
        MenuSaveVO reqVO = new MenuSaveVO();
        reqVO.setName(spec.name());
        reqVO.setPermission(spec.permission());
        reqVO.setType(spec.type());
        reqVO.setSort(spec.sort());
        reqVO.setParentId(parentId);
        reqVO.setPath(spec.path());
        reqVO.setStatus(CommonStatusEnum.ENABLE.getStatus());
        reqVO.setVisible(true);
        reqVO.setKeepAlive(true);
        reqVO.setAlwaysShow(false);
        return reqVO;
    }

    @Override
    public ForayGroupEnum resolveGroupByDeptId(Long deptId) {
        if (deptId == null) {
            return null;
        }
        // 走 ORM 而不是裸 SQL：租户框架已按「系统表走租户、业务表 ignore」配好
        // （application.yaml 的 yudao.tenant.enable=true + ignore-tables），
        // 这里在忽略租户的上下文里读，字典口径与租户无关。
        DeptDO dept = withTenantIgnore(() -> deptMapper.selectById(deptId));
        return dept == null ? null : ForayGroupEnum.ofName(dept.getName());
    }

    @Override
    public ForayGroupEnum resolveGroupByPostId(Long postId) {
        if (postId == null) {
            return null;
        }
        // system_post 继承 BaseDO（无 tenant_id），本来就是全局字典。
        // 注意：按「岗位编码」foray-group-mec 匹配（matchesPostCode），不能拿英文代号 MECHANICAL
        // 去比 —— 实测两者对不上，反查恒为 null，再把唯一岗位算成「无组」。
        PostDO post = postMapper.selectById(postId);
        if (post == null) {
            return null;
        }
        for (ForayGroupEnum group : ForayGroupEnum.list()) {
            if (group.matchesPostCode(post.getCode())) {
                return group;
            }
        }
        return null;
    }

    /**
     * 按组别反查组部门编号。
     *
     * <p>数据权限需要把「我在哪些组」翻译成「能过滤哪些 dept_id」。按名称精确匹配，
     * 且**只取组部门本身**，不取父部门「Foray 战队」——否则一个挂父部门的人会拿到全战队可见范围。
     */
    @Override
    public Long resolveDeptId(ForayGroupEnum group) {
        if (group == null) {
            return null;
        }
        try {
            DeptDO dept = withTenantIgnore(() -> deptMapper.selectOne(
                    DeptDO::getName, group.getDeptName()));

            return dept == null ? null : dept.getId();
        } catch (RuntimeException ex) {
            // 只读查询失败不该让整个请求崩掉：数据权限会退化成「看不到任何组数据」，
            // 比抛 500 更安全（宁可少看，不可越权）。
            log.warn("[resolveDeptId][组({}) 的部门解析失败]", group.getName(), ex);
            return null;
        }
    }

    /**
     * 当前用户可见组 → 部门编号，供前端表单把「组名」翻成后端要的 dept_id。
     *
     * <p>只返回本人可见的组，避免变成一张全量部门表；解析不到的组直接不出现，
     * 前端据此把选项藏起来，而不是让人选一个必被后端拒绝的值。
     */
    public Map<String, Long> resolveMyDeptIds(Long userId) {
        Map<String, Long> result = new LinkedHashMap<>();
        // 站长与维护员本身不在任何一个项目组里，按人查只会得到空 map；
        // 但他们的可见范围是全部组，管理中心要按组显示 deptId、成员查询也要用它当入参。
        // 因此「可见全部组」的角色直接展开全部组的部门编号。
        ForayRoleEnum role = resolveRole(userId);
        boolean allGroups = role != null && role.canViewAllGroups();
        for (ForayGroupEnum group : allGroups ? ForayGroupEnum.list() : getUserGroups(userId)) {
            Long deptId = resolveDeptId(group);
            if (deptId != null) {
                result.put(group.getName(), deptId);
            }
        }
        return result;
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
    @Override
    public ForayRoleEnum resolveRole(Long userId) {
        if (userId == null) {
            return ForayRoleEnum.GUEST;
        }
        // 站位管理员（yudao 的 super_admin）在 foray 口径里就是 ADMIN。
        // 这一条必须放在最前：否则数据权限拿到的角色是 MEMBER，站长连自己组以外的
        // 项目都写不了——菜单看得见、按钮点不通，是最难查的那种不一致（实测踩过）。
        if (isSuperAdmin(userId)) {
            return ForayRoleEnum.ADMIN;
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