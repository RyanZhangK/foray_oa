package cn.iocoder.yudao.module.foray.procurement.util;

import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 采购数据范围（OA-07）：列表 / 详情 / 统计 / 发票共用同一套范围判定。
 *
 * <p>三种范围：
 * <ul>
 *   <li>{@code ALL}：查询权限 + data_scope=1（全部数据）；</li>
 *   <li>{@code DEPT}：查询权限 + data_scope=3/2/4 等本部门/自定义部门；本部门成员（含本人）可见；</li>
 *   <li>{@code SELF}：无查询权限者（只有 create 等）或 data_scope=5，只能看本人。</li>
 * </ul>
 *
 * <p>注意：这里只决定「读范围」。写操作（修改 / 删除 / 提交 / 发票维护）仍由 owner 校验把关，
 * 不因读范围放宽而绕过。
 *
 * @author foray
 */
public final class ProcurementDataScope {

    private final Long loginUserId;
    private final boolean all;
    private final Set<Long> deptIds;

    private ProcurementDataScope(Long loginUserId, boolean all, Set<Long> deptIds) {
        this.loginUserId = loginUserId;
        this.all = all;
        this.deptIds = deptIds == null ? Collections.emptySet() : Collections.unmodifiableSet(deptIds);
    }

    public static ProcurementDataScope all(Long loginUserId) {
        return new ProcurementDataScope(loginUserId, true, Collections.emptySet());
    }

    public static ProcurementDataScope self(Long loginUserId) {
        return new ProcurementDataScope(loginUserId, false, Collections.emptySet());
    }

    public static ProcurementDataScope dept(Long loginUserId, Set<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) {
            return self(loginUserId);
        }
        Set<Long> cleaned = new LinkedHashSet<>();
        for (Long deptId : deptIds) {
            if (deptId != null) {
                cleaned.add(deptId);
            }
        }
        if (cleaned.isEmpty()) {
            return self(loginUserId);
        }
        return new ProcurementDataScope(loginUserId, false, cleaned);
    }

    public Long getLoginUserId() {
        return loginUserId;
    }

    public boolean isAll() {
        return all;
    }

    /**
     * 只能看本人（无查询权限 / self 数据范围）。
     */
    public boolean isSelfOnly() {
        return !all && deptIds.isEmpty();
    }

    public Set<Long> getDeptIds() {
        return deptIds;
    }

    /**
     * 申请是否落在本范围内。注意范围是读范围，写操作仍要 owner 校验。
     */
    public boolean canRead(ProcurementApplicationDO application) {
        if (application == null) {
            return false;
        }
        if (all) {
            return true;
        }
        if (loginUserId == null) {
            return false;
        }
        if (Objects.equals(loginUserId, application.getStartUserId())) {
            return true;
        }
        return application.getDeptId() != null && deptIds.contains(application.getDeptId());
    }

}
