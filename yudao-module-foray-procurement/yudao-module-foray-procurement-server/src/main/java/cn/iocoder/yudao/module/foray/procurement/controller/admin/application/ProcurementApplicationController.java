package cn.iocoder.yudao.module.foray.procurement.controller.admin.application;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationStatisticsRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSubmitReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationUpdateStatusReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementReconcileRespVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementItemDO;
import cn.iocoder.yudao.module.foray.procurement.service.application.ProcurementApplicationService;
import cn.iocoder.yudao.module.foray.procurement.service.item.ProcurementItemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.*;

/**
 * 采购申请 Controller
 *
 * 权限矩阵（审批权与维护权分离）：
 * <pre>
 *   foray:procurement:query          查看（全部数据）/ 下载任何发票
 *   foray:procurement:create         新增
 *   foray:procurement:update         修改
 *   foray:procurement:delete         删除
 *   foray:procurement:submit         提交审批
 *   foray:procurement:cancel         撤销审批
 *   foray:procurement:purchase       采购完成
 *   foray:procurement:close          关闭
 *   foray:procurement:invoice:create 上传发票
 *   foray:procurement:invoice:delete 删除发票
 *   foray:procurement:reconcile      厂商审批对账（运维/维护专用，不绑真实角色、不含任何审批动作）
 * </pre>
 * 数据范围（OA-07）：列表 / 详情 / 统计 / 发票共用 ProcurementDataScopeResolver（查询权限 + data_scope），
 * 写操作仍要求申请人本人。
 * 维护员（维护角色）拿不到审批相关能力：审批动作全部发生在 BPM 任务中心，由流程定义里的
 * 「发起人部门负责人」候选人策略授予，本模块的 Controller 不提供任何「改审批状态」的接口。
 *
 * @author foray
 */
@Tag(name = "管理后台 - Foray 采购申请")
@RestController
@RequestMapping("/foray/procurement/application")
@Validated
public class ProcurementApplicationController {

    @Resource
    private ProcurementApplicationService applicationService;
    @Resource
    private ProcurementItemService itemService;

    @PostMapping("/create")
    @Operation(summary = "创建采购申请（草稿）")
    @PreAuthorize("@ss.hasPermission('foray:procurement:create')")
    public CommonResult<Long> createApplication(@Valid @RequestBody ProcurementApplicationSaveVO createReqVO) {
        return success(applicationService.createApplication(getLoginUserId(), getLoginUserDeptId(), createReqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改采购申请（仅草稿 / 已驳回）")
    @PreAuthorize("@ss.hasPermission('foray:procurement:update')")
    public CommonResult<Boolean> updateApplication(@Valid @RequestBody ProcurementApplicationSaveVO updateReqVO) {
        applicationService.updateApplication(getLoginUserId(), updateReqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除采购申请（仅草稿 / 已驳回）")
    @PreAuthorize("@ss.hasPermission('foray:procurement:delete')")
    public CommonResult<Boolean> deleteApplication(@RequestParam("id") Long id) {
        applicationService.deleteApplication(getLoginUserId(), id);
        return success(true);
    }

    @DeleteMapping("/delete-list")
    @Operation(summary = "批量删除采购申请")
    @PreAuthorize("@ss.hasPermission('foray:procurement:delete')")
    public CommonResult<Boolean> deleteApplicationList(@RequestParam("ids") @NotEmpty List<Long> ids) {
        applicationService.deleteApplicationList(getLoginUserId(), ids);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得采购申请详情", description = "申请人与拥有查询权限的人可见")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query') or @ss.hasPermission('foray:procurement:create')")
    public CommonResult<ProcurementApplicationRespVO> getApplication(@RequestParam("id") @NotNull Long id) {
        // 可见性由统一数据范围函数决定（OA-07）：无权限=仅本人；本部门=本部门成员含本人；全部=全租户。
        ProcurementApplicationDO application = applicationService.getApplicationForUser(id, getLoginUserId());
        ProcurementApplicationRespVO respVO = BeanUtils.toBean(application, ProcurementApplicationRespVO.class);
        List<ProcurementItemDO> items = itemService.getItemListByApplicationId(id);
        respVO.setItems(BeanUtils.toBean(items, ProcurementItemRespVO.class));
        return success(respVO);
    }

    @GetMapping("/page")
    @Operation(summary = "获得采购申请分页")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query') or @ss.hasPermission('foray:procurement:create')")
    public CommonResult<PageResult<ProcurementApplicationRespVO>> getApplicationPage(
            @Valid ProcurementApplicationPageReqVO pageReqVO) {
        PageResult<ProcurementApplicationDO> pageResult = applicationService.getApplicationPage(pageReqVO,
                getLoginUserId());
        return success(BeanUtils.toBean(pageResult, ProcurementApplicationRespVO.class));
    }

    @GetMapping("/statistics")
    @Operation(summary = "获得采购申请统计", description = "与列表相同的过滤条件与数据范围，同一 where 全量聚合；"
            + "固定返回 0..7 八项状态计数、在途/已审批数量与已审批金额（2 位小数字符串）")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query') or @ss.hasPermission('foray:procurement:create')")
    public CommonResult<ProcurementApplicationStatisticsRespVO> getApplicationStatistics(
            @Valid ProcurementApplicationPageReqVO reqVO) {
        return success(applicationService.getApplicationStatistics(reqVO, getLoginUserId()));
    }

    @PostMapping("/reconcile")
    @Operation(summary = "对账采购审批状态", description = "只读 BPM 真值并修正本地可确定的偏差；dryRun=true 仅报告；"
            + "不创建流程实例、不改金额、不绕过 owner/状态校验；歧义只报告不写库")
    @PreAuthorize("@ss.hasPermission('foray:procurement:reconcile')")
    public CommonResult<ProcurementReconcileRespVO> reconcile(@Valid @RequestBody ProcurementReconcileReqVO reqVO) {
        return success(applicationService.reconcile(reqVO, getLoginUserId()));
    }

    @PostMapping("/submit")
    @Operation(summary = "提交审批", description = "仅申请人本人、草稿或已驳回状态可提交；审批人为申请人部门负责人")
    @PreAuthorize("@ss.hasPermission('foray:procurement:submit')")
    public CommonResult<String> submitApplication(@Valid @RequestBody ProcurementApplicationSubmitReqVO reqVO) {
        return success(applicationService.submitApplication(getLoginUserId(), reqVO.getId(), reqVO.getReason()));
    }

    @PostMapping("/cancel")
    @Operation(summary = "撤销审批", description = "申请人撤销审批中的单据，BPM 流程同步取消")
    @PreAuthorize("@ss.hasPermission('foray:procurement:cancel')")
    public CommonResult<Boolean> cancelApplication(@Valid @RequestBody ProcurementApplicationUpdateStatusReqVO reqVO) {
        applicationService.cancelApplication(getLoginUserId(), reqVO.getId(), reqVO.getReason());
        return success(true);
    }

    @PostMapping("/purchase")
    @Operation(summary = "标记采购完成", description = "已审批 → 已采购；采购由维护 / 采购角色执行，故不再要求「本人」")
    @PreAuthorize("@ss.hasPermission('foray:procurement:purchase')")
    public CommonResult<Boolean> purchaseApplication(@Valid @RequestBody ProcurementApplicationUpdateStatusReqVO reqVO) {
        applicationService.purchaseApplication(getLoginUserId(), reqVO.getId(), reqVO.getReason());
        return success(true);
    }

    @PostMapping("/close")
    @Operation(summary = "关闭采购申请", description = "已审批 / 已采购 → 已关闭")
    @PreAuthorize("@ss.hasPermission('foray:procurement:close')")
    public CommonResult<Boolean> closeApplication(@Valid @RequestBody ProcurementApplicationUpdateStatusReqVO reqVO) {
        applicationService.closeApplication(getLoginUserId(), reqVO.getId(), reqVO.getReason());
        return success(true);
    }

}