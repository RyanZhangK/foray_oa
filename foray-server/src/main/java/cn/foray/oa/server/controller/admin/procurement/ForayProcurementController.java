package cn.foray.oa.server.controller.admin.procurement;

import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveLogRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementApproveReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceListRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementInvoiceSaveReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementPageReqVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementRespVO;
import cn.foray.oa.server.controller.admin.procurement.vo.ForayProcurementSaveReqVO;
import cn.foray.oa.server.service.procurement.ForayProcurementInvoiceService;
import cn.foray.oa.server.service.procurement.ForayProcurementService;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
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

/**
 * 管理后台 - Foray 物资采购。
 *
 * <p>权限码 {@code foray:procurement:*} 与其它 foray 业务同构，由
 * {@code ForayGroupMappingServiceImpl#seedMenus} 落库。两层门禁并存：
 * 方法上的 {@code @PreAuthorize} 管「这个角色能不能调这个接口」，
 * Service 里的组维度校验管「这条数据是不是他该动的」——只靠前者漏掉跨组越权。
 */
@Tag(name = "管理后台 - Foray 物资采购")
@RestController
@RequestMapping("/foray/procurement")
@Validated
public class ForayProcurementController {

    @Resource
    private ForayProcurementService procurementService;

    @Resource
    private ForayProcurementInvoiceService invoiceService;

    @PostMapping("/create")
    @Operation(summary = "创建采购单")
    @PreAuthorize("@ss.hasPermission('foray:procurement:create')")
    public CommonResult<Long> createProcurement(@Valid @RequestBody ForayProcurementSaveReqVO reqVO) {
        return success(procurementService.createProcurement(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PutMapping("/update")
    @Operation(summary = "修改采购单")
    @PreAuthorize("@ss.hasPermission('foray:procurement:update')")
    public CommonResult<Boolean> updateProcurement(@Valid @RequestBody ForayProcurementSaveReqVO reqVO) {
        procurementService.updateProcurement(reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除采购单")
    @Parameter(name = "id", description = "采购单编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:procurement:delete')")
    public CommonResult<Boolean> deleteProcurement(@RequestParam("id") Long id) {
        procurementService.deleteProcurement(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得采购单详情")
    @Parameter(name = "id", description = "采购单编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query')")
    public CommonResult<ForayProcurementRespVO> getProcurement(@RequestParam("id") Long id) {
        return success(procurementService.getProcurement(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    @GetMapping("/page")
    @Operation(summary = "获得采购单分页")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query')")
    public CommonResult<PageResult<ForayProcurementRespVO>> getProcurementPage(@Valid ForayProcurementPageReqVO reqVO) {
        return success(procurementService.getProcurementPage(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PostMapping("/approve")
    @Operation(summary = "组长批复采购单")
    @Parameter(name = "id", description = "采购单编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:procurement:approve')")
    public CommonResult<Boolean> approveProcurement(@RequestParam("id") Long id,
                                                    @Valid @RequestBody ForayProcurementApproveReqVO reqVO) {
        procurementService.approveProcurement(id, reqVO, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

    @GetMapping("/approve-logs")
    @Operation(summary = "获得采购单的审批日志")
    @Parameter(name = "id", description = "采购单编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:procurement:query')")
    public CommonResult<List<ForayProcurementApproveLogRespVO>> getApproveLogs(@RequestParam("id") Long id) {
        return success(procurementService.getApproveLogs(id, SecurityFrameworkUtils.getLoginUserId()));
    }

    // ==================== 发票 ====================
    // 发票单独用 foray:procurement:invoice 权限码：录入发票是财务对账动作，
    // 与「能看采购单」不是一件事（组长 / 维护员 / 站长才有）。

    @GetMapping("/invoice/list")
    @Operation(summary = "获得采购单的发票列表")
    @Parameter(name = "procurementId", description = "采购单编号", required = true, example = "12")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice')")
    public CommonResult<ForayProcurementInvoiceListRespVO> getInvoiceList(
            @RequestParam("procurementId") Long procurementId) {
        return success(invoiceService.getInvoiceList(procurementId, SecurityFrameworkUtils.getLoginUserId()));
    }

    @PostMapping("/invoice/create")
    @Operation(summary = "新增采购发票")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice')")
    public CommonResult<Long> createInvoice(@Valid @RequestBody ForayProcurementInvoiceSaveReqVO reqVO) {
        return success(invoiceService.createInvoice(reqVO, SecurityFrameworkUtils.getLoginUserId()));
    }

    @DeleteMapping("/invoice/delete")
    @Operation(summary = "删除采购发票")
    @Parameter(name = "id", description = "发票编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice')")
    public CommonResult<Boolean> deleteInvoice(@RequestParam("id") Long id) {
        invoiceService.deleteInvoice(id, SecurityFrameworkUtils.getLoginUserId());
        return success(true);
    }

}