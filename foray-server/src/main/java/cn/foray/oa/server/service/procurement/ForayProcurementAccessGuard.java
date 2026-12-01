package cn.foray.oa.server.service.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementGroupDO;
import cn.foray.oa.server.dal.mysql.procurement.ForayProcurementGroupMapper;
import cn.foray.oa.server.service.support.ForayDataScopeHelper;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.List;

import static cn.foray.oa.server.enums.ForayErrorCodeConstants.NO_DATA_PERMISSION;

/**
 * 采购域的数据权限闸门（采购单 / 发票共用）。
 *
 * <p>为什么单独抽一个组件：发票是挂在采购单下的子资源，它的「能不能写」取决于<strong>采购单所属组</strong>，
 * 与发票自己的列无关。这段判定原本写在 {@link ForayProcurementServiceImpl} 的私有方法里，
 * 发票服务要用就只能复制一遍——复制出来的两份权限判定迟早会分叉（典型分叉点：
 * 有人只改了其中一份的 {@code canWriteAllGroups} / {@code isAllGroups}），
 * 所以统一到这里，采购与发票都调它。
 *
 * <p>读与写的差别是刻意的：
 * <ul>
 *   <li><b>读</b>用 {@code scope.isAllGroups()}（站长 + 维护员都能看全部组）；</li>
 *   <li><b>写</b>用 {@code role.canWriteAllGroups()}（仅站长；维护员跨部门只读，见 plan §6.2）。</li>
 * </ul>
 * 这两处用错任何一个都会造成越权或误拦，改动前先读 {@code ForayDataScopeHelper} 的注释。
 */
@Component
public class ForayProcurementAccessGuard {

    @Resource
    private ForayProcurementGroupMapper groupMapper;

    /**
     * 写权限：站长可跨组写；其余角色要求采购单至少有一个申请组落在可见集合里。
     *
     * @param procurementId 采购单编号
     * @param scope         调用者的数据可见范围
     */
    public void requireWritable(Long procurementId, ForayDataScopeHelper.DataScope scope) {
        if (scope.getRole() != null && scope.getRole().canWriteAllGroups()) {
            return;
        }
        if (!hitVisibleGroup(procurementId, scope.getDeptFilter())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 读权限：看得见全部组直接放行，否则要求采购单命中可见组。
     *
     * @param procurementId 采购单编号
     * @param scope         调用者的数据可见范围
     */
    public void requireReadable(Long procurementId, ForayDataScopeHelper.DataScope scope) {
        if (scope.isAllGroups()) {
            return;
        }
        if (!hitVisibleGroup(procurementId, scope.getDeptFilter())) {
            throw new ServiceException(NO_DATA_PERMISSION);
        }
    }

    /**
     * 采购单的申请组是否与可见部门集合相交。
     *
     * @param procurementId 采购单编号
     * @param visibleDeptIds 可见部门编号；{@code null} 表示不限制
     * @return 是否命中
     */
    public boolean hitVisibleGroup(Long procurementId, List<Long> visibleDeptIds) {
        if (visibleDeptIds == null) {
            return true;
        }
        for (ForayProcurementGroupDO group : groupMapper.selectListByProcurementId(procurementId)) {
            if (visibleDeptIds.contains(group.getDeptId())) {
                return true;
            }
        }
        return false;
    }

}