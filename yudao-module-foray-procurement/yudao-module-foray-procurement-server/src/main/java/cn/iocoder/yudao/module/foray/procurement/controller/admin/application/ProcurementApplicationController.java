package cn.iocoder.yudao.module.foray.procurement.controller.admin.application;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationPageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSaveVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationSubmitReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementApplicationUpdateStatusReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.application.vo.ProcurementItemRespVO;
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
 * </pre>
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
    private SecurityFrameworkService securityFrameworkService;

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
        // admin（foray:procurement:query）可查看全部单据；否则只允许查看本人发起的单据（Service 内校验并报 1_020_000_028）。
        ProcurementApplicationDO application = applicationService.getApplicationForUser(id, getLoginUserId(),
                securityFrameworkService.hasPermission("foray:procurement:query"));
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
                getLoginUserId(), securityFrameworkService.hasPermission("foray:procurement:query"));
        return success(BeanUtils.toBean(pageResult, ProcurementApplicationRespVO.class));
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