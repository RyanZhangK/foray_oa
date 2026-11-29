package cn.foray.oa.module.core.group;

import cn.foray.oa.module.core.group.dto.ForayGroupMenuRespDTO;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 导航目录：与前端 {@code web/src/portal/nav.ts} 的 {@code NAV} 逐条对齐的只读快照。
 *
 * <p>为什么在 Java 侧再抄一份：后端要回答「这个用户能看到哪些页面」，得有同一份目录；
 * 让前端把 NAV 传上来做判定等于把权限交给客户端。两份的一致性由
 * {@code tests/test_group_scope.py} 逐条比对（href / no / name / en / 分组标签），
 * 任何一侧改动而另一侧没跟上，测试立刻变红。
 *
 * <p>编号是全站主键式标识，只追加不重排（见 nav.ts 头注释）。
 */
public final class ForayMenuCatalog {

    /**
     * 一条导航项。字段名与 nav.ts 的 {@code NavItem} 一一对应，序列化后前端可直接渲染。
     */
    public record Menu(String href, String no, String name, String en, String section) {
    }

    private static final List<Menu> MENUS = List.of(
            // MANAGEMENT
            new Menu("/overview", "01", "总览", "OVERVIEW", "MANAGEMENT"),
            new Menu("/attendance", "02", "考勤", "ATTENDANCE", "MANAGEMENT"),
            new Menu("/projects", "03", "项目", "PROJECTS", "MANAGEMENT"),
            new Menu("/tasks", "04", "事项", "TASKS", "MANAGEMENT"),
            new Menu("/procurement", "05", "物资采购", "PROCUREMENT", "MANAGEMENT"),
            new Menu("/schedule", "06", "日程", "SCHEDULE", "MANAGEMENT"),
            // PERSONAL
            new Menu("/", "07", "工作台", "WORKBENCH", "PERSONAL"),
            // DIAGNOSTICS
            new Menu("/quality", "08", "数据质量", "DATA QUALITY", "DIAGNOSTICS"));

    /**
     * 访客固定可见：工作台 + 日程。两者都是「不涉及他人数据」的页面。
     */
    private static final Set<String> GUEST_MENUS = Set.of("/", "/schedule");

    /**
     * 普通成员固定可见：总览、项目、事项、物资采购、工作台、日程。
     *
     * <p>不含考勤（考勤明细涉他人工时）与数据质量（诊断入口，运营内部用）。
     */
    private static final Set<String> MEMBER_MENUS = Set.of(
            "/overview", "/projects", "/tasks", "/procurement", "/", "/schedule");

    /**
     * 组长 / 维护员在成员基础上多出考勤与数据质量。
     */
    private static final Set<String> LEADER_MENUS = Set.of(
            "/overview", "/attendance", "/projects", "/tasks", "/procurement", "/schedule", "/", "/quality");

    private ForayMenuCatalog() {
    }

    /**
     * 全部导航项（不可变）。
     */
    public static List<Menu> list() {
        return MENUS;
    }

    /**
     * 按 href 查导航项，未命中返回 {@code null}。
     */
    public static Menu of(String href) {
        if (href == null) {
            return null;
        }
        for (Menu menu : MENUS) {
            if (menu.href().equals(href)) {
                return menu;
            }
        }
        return null;
    }

    /**
     * 给定战队角色与所辖组别，算出可见导航项。
     *
     * <p>规则（与 plan.md 4.2「按组看到不同菜单」对齐）：
     * <ol>
     *   <li>站长：全部菜单；</li>
     *   <li>组长 / 维护员：{@link #LEADER_MENUS}；</li>
     *   <li>队员：{@link #MEMBER_MENUS}；</li>
     *   <li>访客：{@link #GUEST_MENUS}；</li>
     *   <li>没有任何组的成员（groups 为空）再降一级：除访客菜单外不给业务菜单，
     *       避免「还没分组的实习生」看到全队数据。</li>
     * </ol>
     */
    public static List<Menu> visibleMenus(ForayRoleEnum role, Set<ForayGroupEnum> groups) {
        Set<String> allowed;
        Set<ForayGroupEnum> safeGroups = groups == null ? Set.of() : groups;
        if (role == ForayRoleEnum.ADMIN) {
            return MENUS;
        }
        if (safeGroups.isEmpty()) {
            allowed = GUEST_MENUS;
        } else if (role.atLeast(ForayRoleEnum.MAINTAINER)) {
            allowed = LEADER_MENUS;
        } else if (role == ForayRoleEnum.MEMBER) {
            allowed = MEMBER_MENUS;
        } else {
            allowed = GUEST_MENUS;
        }
        List<Menu> result = new ArrayList<>(allowed.size());
        for (Menu menu : MENUS) {
            if (allowed.contains(menu.href())) {
                result.add(menu);
            }
        }
        return result;
    }

    /**
     * 组装 {@link ForayGroupMenuRespDTO}。
     */
    public static ForayGroupMenuRespDTO toResp(Long userId, ForayRoleEnum role, Set<ForayGroupEnum> groups) {
        List<Menu> visible = visibleMenus(role, groups);
        List<String> hrefs = visible.stream().map(Menu::href).toList();
        List<ForayGroupMenuRespDTO.MenuItem> items = visible.stream()
                .map(menu -> new ForayGroupMenuRespDTO.MenuItem(
                        menu.href(), menu.no(), menu.name(), menu.en(), menu.section()))
                .toList();
        // 组别代号按 ForayGroupEnum 声明顺序输出，避免 HashSet 迭代顺序导致前端抖动
        Set<ForayGroupEnum> ordered = new LinkedHashSet<>();
        for (ForayGroupEnum group : ForayGroupEnum.list()) {
            if (groups != null && groups.contains(group)) {
                ordered.add(group);
            }
        }
        ForayGroupMenuRespDTO resp = new ForayGroupMenuRespDTO();
        resp.setUserId(userId);
        resp.setRole(role.getCode());
        resp.setViewableGroups(ForayGroupMenuRespDTO.toCodes(new ArrayList<>(ordered)));
        resp.setMenus(hrefs);
        resp.setItems(items);
        return resp;
    }

    /**
     * 供测试直接取用的「组别 → 可见菜单」摘要，避免测试里重复实现规则。
     */
    public static Map<ForayRoleEnum, List<String>> roleMatrix() {
        return Map.of(
                ForayRoleEnum.ADMIN, visibleMenus(ForayRoleEnum.ADMIN, Set.of(ForayGroupEnum.MECHANICAL))
                        .stream().map(Menu::href).toList(),
                ForayRoleEnum.LEADER, visibleMenus(ForayRoleEnum.LEADER, Set.of(ForayGroupEnum.MECHANICAL))
                        .stream().map(Menu::href).toList(),
                ForayRoleEnum.MEMBER, visibleMenus(ForayRoleEnum.MEMBER, Set.of(ForayGroupEnum.MECHANICAL))
                        .stream().map(Menu::href).toList(),
                ForayRoleEnum.GUEST, visibleMenus(ForayRoleEnum.GUEST, Set.of(ForayGroupEnum.MECHANICAL))
                        .stream().map(Menu::href).toList());
    }

}