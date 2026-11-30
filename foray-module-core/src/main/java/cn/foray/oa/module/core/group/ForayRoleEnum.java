package cn.foray.oa.module.core.group;

import java.util.Arrays;
import java.util.List;

/**
 * 战队角色口径。
 *
 * <p>与 yudao 的「系统角色」分开：系统角色（{@code system_role}）管后台菜单与接口权限，
 * 是框架层面的门禁；战队角色管业务落笔权限（谁能改别人组的事、谁能审批采购），
 * 是 plan.md 阶段 2 / 4 的业务语义。两者用不同的名字（{@code foray_leader} 等）挂在
 * yudao 的角色表上，互不覆盖。
 */
public enum ForayRoleEnum {

    /** 站长：跨全部组的读写，含系统管理菜单 */
    ADMIN("admin", "站长", "foray_admin", 50),

    /** 组长：本组读写、其他组只读；采购审批的唯一授予者 */
    LEADER("leader", "组长", "foray_leader", 40),

    /** 维护员：本组读写、其他组只读，采购可录不可批；数据质量页访问（对应旧门户 leader_approval 是唯一受限列，见 plan §6.2「维护者=跨部门只读」） */
    MAINTAINER("maintainer", "维护员", "foray_maintainer", 30),

    /** 队员：本组只读 + 个人工作台可写 */
    MEMBER("member", "队员", "foray_member", 20),

    /** 访客：只读总览与日程，看不到考勤明细与采购金额 */
    GUEST("guest", "访客", "foray_guest", 10);

    private final String code;

    private final String label;

    /**
     * 落到 yudao {@code system_role.code} 的取值。加 {@code foray_} 前缀是为了不和官方
     * 示例角色（{@code super_admin} / {@code common}）或运营自建角色撞编码。
     */
    private final String systemRoleCode;

    /**
     * 权限等级，数值越大权限越大；用于「是否至少具备某角色」的比较，不要直接暴露给前端。
     */
    private final int level;

    ForayRoleEnum(String code, String label, String systemRoleCode, int level) {
        this.code = code;
        this.label = label;
        this.systemRoleCode = systemRoleCode;
        this.level = level;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public String getSystemRoleCode() {
        return systemRoleCode;
    }

    public int getLevel() {
        return level;
    }

    /**
     * 按代号查角色（大小写不敏感），未命中返回 {@link #GUEST}。
     *
     * <p>为什么未命中不返回 null：调用方拿到的角色要直接决定「能看什么」，
     * 返回 null 会逼每处调用都判空，漏判一处就是越权。默认降到最低权限更安全。
     */
    public static ForayRoleEnum ofCode(String code) {
        if (code == null) {
            return GUEST;
        }
        String trimmed = code.trim();
        for (ForayRoleEnum role : values()) {
            if (role.code.equalsIgnoreCase(trimmed)) {
                return role;
            }
        }
        return GUEST;
    }

    /**
     * 按 yudao 角色编码查战队角色，未命中返回 {@code null}（这里不能兜底成 GUEST：
     * 一个用户可能只挂了官方角色，此时他压根没有战队角色，调用方需要区分「访客」与「没有角色」）。
     */
    public static ForayRoleEnum ofSystemRoleCode(String systemRoleCode) {
        if (systemRoleCode == null) {
            return null;
        }
        String trimmed = systemRoleCode.trim();
        for (ForayRoleEnum role : values()) {
            if (role.systemRoleCode.equalsIgnoreCase(trimmed)) {
                return role;
            }
        }
        return null;
    }

    /**
     * 是否至少具备 required 这个等级的权限。
     */
    public boolean atLeast(ForayRoleEnum required) {
        return this.level >= required.level;
    }

    /**
     * 是否可见全部组（站长与维护员）。
     *
     * <p>「看得见全部组」与「写得动全部组」是两个能力，不能混用：维护员按 plan §6.2 是
     * <b>跨部门只读</b>（能看全部组、连数据质量页），但没有跨组写权限。所以可见范围
     * 用本方法，写范围用 {@link #canWriteAllGroups()}。
     */
    public boolean canViewAllGroups() {
        return this == ADMIN || this == MAINTAINER;
    }

    /**
     * 是否拥有跨组写权限（仅站长）。
     *
     * <p>只能显式列举，不能用等级比较：{@code atLeast(MAINTAINER)} 会把组长也包含进来，
     * 让组长跑到别的组建项目（实测越权）；而「维护员与站长」这个集合又是把维护员的
     * 跨组<b>读</b>错当成了跨组<b>写</b>，与 plan §6.2「维护者 = 跨部门只读」冲突。
     * 收敛后：跨组写只有站长一人，维护员/组长/队员都只能写本组。
     */
    public boolean canWriteAllGroups() {
        return this == ADMIN;
    }

    /**
     * 是否允许审批采购（对应旧门户 leader_approval 列，唯一受限字段）。
     */
    public boolean canApproveProcurement() {
        return atLeast(LEADER);
    }

    /**
     * 按权限从高到低返回全部角色。
     */
    public static List<ForayRoleEnum> listByLevel() {
        return Arrays.stream(values())
                .sorted((a, b) -> Integer.compare(b.level, a.level))
                .toList();
    }

}