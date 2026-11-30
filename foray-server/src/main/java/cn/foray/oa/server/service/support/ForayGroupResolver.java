package cn.foray.oa.server.service.support;

import cn.foray.oa.module.core.group.ForayGroupEnum;
import cn.foray.oa.module.core.group.ForayGroupMappingService;
import cn.foray.oa.server.service.migration.ForayLegacyFieldReader;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 迁移期把旧表里的「组名 / 姓名 / 飞书 user_id」翻译成新库主键。
 *
 * <p>为什么不复用业务侧的 {@link cn.foray.oa.server.service.support.ForayDataScopeHelper}：
 * 那个类做的是「当前登录用户能看到什么」，靠的是请求上下文；迁移是离线批处理，
 * 没有登录人，只有旧表里的文本，判断依据完全不同。
 *
 * <p>人员匹配严格按 docs/stage0-id-mapping.md §3 的四级顺序：
 * <ol>
 *   <li>飞书 user_id 命中（最高置信，历史改名的同学也能对上）；</li>
 *   <li>姓名唯一命中（只在这一级才允许「靠名字认人」）；</li>
 *   <li>重名 → 不匹配，进人工确认清单；</li>
 *   <li>不存在 → 进人工确认清单，整行数据保留但引用置空。</li>
 * </ol>
 * 迁移期间<b>不新建账号</b>：新账号需要开通权限、绑定岗位，应由人工在后台建好再重跑。
 */
@Slf4j
@Component
public class ForayGroupResolver {

    /**
     * 旧表里组名带「组」后缀（机械组），新部门名是裸组名（机械）。
     * 这里两种写法都认，避免因为一个后缀把整个部门的项目都判定成「未知组」。
     */
    private static final String GROUP_SUFFIX = "组";

    @Resource
    private ForayGroupMappingService groupMappingService;

    @Resource
    private AdminUserService adminUserService;

    @Resource
    private ForayLegacyFieldReader reader;


    /**
     * 全部组 → 部门编号。解析失败的组不放进结果（调用方据此记 issue）。
     */
    public Map<ForayGroupEnum, Long> resolveDeptIds() {
        Map<ForayGroupEnum, Long> result = new HashMap<>();
        for (ForayGroupEnum group : ForayGroupEnum.list()) {
            Long deptId = groupMappingService.resolveDeptId(group);
            if (deptId != null) {
                result.put(group, deptId);
            }
        }
        return result;
    }

    /**
     * 单个旧组名 → 部门编号；无法识别返回 null。
     */
    public Long resolveDeptId(String legacyGroupName) {
        ForayGroupEnum group = matchedGroup(legacyGroupName);
        return group == null ? null : groupMappingService.resolveDeptId(group);
    }

    /**
     * 旧组名列表 → 部门编号列表（去重、保序、跳过无法识别的）。
     */
    public List<Long> resolveDeptIds(Collection<String> legacyGroupNames) {
        List<Long> result = new ArrayList<>();
        for (String name : legacyGroupNames) {
            ForayGroupEnum group = matchedGroup(name);
            if (group == null) {
                continue;
            }
            Long deptId = groupMappingService.resolveDeptId(group);
            if (deptId != null && !result.contains(deptId)) {
                result.add(deptId);
            }
        }
        return result;
    }

    /**
     * 旧组名列表里的第一个可识别组 → 主责部门编号。
     */
    public Long resolveFirstDeptId(Collection<String> legacyGroupNames) {
        List<Long> ids = resolveDeptIds(legacyGroupNames);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * 旧组名 → 组别枚举（认「机械」「机械组」「MECHANICAL」三种写法）。
     */
    public ForayGroupEnum matchedGroup(String legacyGroupName) {
        if (legacyGroupName == null || legacyGroupName.isBlank()) {
            return null;
        }
        String trimmed = legacyGroupName.trim();
        ForayGroupEnum group = ForayGroupEnum.ofName(trimmed);
        if (group != null) {
            return group;
        }
        if (trimmed.endsWith(GROUP_SUFFIX)) {
            group = ForayGroupEnum.ofName(trimmed.substring(0, trimmed.length() - GROUP_SUFFIX.length()));
            if (group != null) {
                return group;
            }
        }
        return ForayGroupEnum.ofCode(trimmed);
    }

    /**
     * 人员解析结果。
     *
     * @param userId    命中的新库用户编号；null 表示没匹配上
     * @param matchWay  匹配方式：feishu_id / name_unique / username_unique / ambiguous_name / missing
     * @param legacyName 旧表里的姓名，用于人工清单展示
     */
    public record UserMatch(Long userId, String matchWay, String legacyName) {

        public boolean matched() {
            return userId != null;
        }
    }

    /**
     * 按旧人员引用解析用户编号；匹配不上返回 null 并回填 {@code matchWay}。
     */
    public UserMatch matchUser(ForayLegacyFieldReader.Person person) {
        if (person == null) {
            return new UserMatch(null, "missing", null);
        }
        if (person.openId() != null && !person.openId().isBlank()) {
            List<AdminUserDO> byFeishu = withTenantIgnore(() -> findByOpenIds(List.of(person.openId())));
            if (byFeishu.size() == 1) {
                return new UserMatch(byFeishu.get(0).getId(), "feishu_id", person.name());
            }
        }
        if (person.name() == null || person.name().isBlank()) {
            return new UserMatch(null, "missing", person.name());
        }
        String raw = person.name().trim();
        List<AdminUserDO> sameName = withTenantIgnore(() -> adminUserService.getUserListByNickname(raw));
        List<AdminUserDO> enabled = sameName.stream().filter(this::isEnabled).toList();
        if (enabled.size() == 1) {
            return new UserMatch(enabled.get(0).getId(), "name_unique", raw);
        }
        if (enabled.size() > 1) {
            return new UserMatch(null, "ambiguous_name", raw);
        }
        // 第三级：旧表里常常直接写登录名（花名册的「姓名」列放的就是 mec001 这种账号名，
        // 而 system_users.nickname 存的是中文「机械小王」）。只按 nickname 查会把明明存在的人
        // 判成 missing，逼人工逐条绑定——实测 12 条未解决里 7 条是这么来的。
        AdminUserDO byUsername = withTenantIgnore(() -> adminUserService.getUserByUsername(raw));
        if (isEnabled(byUsername)) {
            return new UserMatch(byUsername.getId(), "username_unique", raw);
        }
        return new UserMatch(null, "missing", raw);
    }

    /**
     * 批量解析，跳过匹配不上的。
     */
    public List<Long> resolveUserIds(List<ForayLegacyFieldReader.Person> persons) {
        Set<Long> result = new LinkedHashSet<>();
        for (ForayLegacyFieldReader.Person person : persons) {
            UserMatch match = matchUser(person);
            if (match.matched()) {
                result.add(match.userId());
            }
        }
        return new ArrayList<>(result);
    }

    /**
     * 旧表里直接写姓名文本的列（值日表的「值日人员」）。
     */
    public List<UserMatch> matchByNames(List<String> names) {
        List<UserMatch> result = new ArrayList<>();
        for (String name : names) {
            result.add(matchUser(new ForayLegacyFieldReader.Person(null, name)));
        }
        return result;
    }

    /**
     * 是否启用账号。迁移期间只认已启用的账号：停用账号往往意味着离职，
     * 把它们的旧数据挂到停用账号上反而会让报表出现幽灵成员。
     */
    private boolean isEnabled(AdminUserDO user) {
        return user != null && user.getStatus() != null && user.getStatus() == 0;
    }

    /**
     * 按飞书 open_id 批量找账号。
     *
     * <p>阶段 1 只同步了 {@code system_users} 的基础列（tenant/username/nickname/dept/mobile/status），
     * 没有单独的 open_id 列。当前约定是「open_id 命中」退化为「姓名唯一命中」，
     * 等通讯录同步补上 open_id 列后再启用这一级——在此之前它返回空，
     * 匹配会继续走姓名那一级，行为与文档 §3 的「第二级」一致。
     */
    private List<AdminUserDO> findByOpenIds(List<String> openIds) {
        log.debug("[findByOpenIds] 尚无 open_id 索引，退回姓名匹配：{}", openIds);
        return List.of();
    }

    private <T> T withTenantIgnore(Supplier<T> action) {
        Boolean previous = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            return action.get();
        } finally {
            TenantContextHolder.setIgnore(Boolean.TRUE.equals(previous));
        }
    }

}