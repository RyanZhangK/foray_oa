package cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoicePageReqVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceRespVO;
import cn.iocoder.yudao.module.foray.procurement.controller.admin.invoice.vo.ProcurementInvoiceSaveVO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementInvoiceDO;
import cn.iocoder.yudao.module.foray.procurement.service.invoice.ProcurementInvoiceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 采购发票 Controller
 *
 * 文件下载一律走 {@code /download}，由服务端做归属校验后以字节流返回：
 * 不返回 fileUrl，避免前端把 infra 文件地址当作公开直链对外分享。
 *
 * @author foray
 */
@Tag(name = "管理后台 - Foray 采购发票")
@RestController
@RequestMapping("/foray/procurement/invoice")
@Validated
public class ProcurementInvoiceController {

    @Resource
    private SecurityFrameworkService securityFrameworkService;

    @Resource
    private ProcurementInvoiceService invoiceService;

    @PostMapping("/upload")
    @Operation(summary = "上传发票", description = "文件经 infra 文件服务存储，本接口只登记 URL 与元数据")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice:create')")
    public CommonResult<Long> uploadInvoice(@Valid @ModelAttribute ProcurementInvoiceSaveVO saveVO,
                                            @RequestPart("file") MultipartFile file) {
        return success(invoiceService.createInvoice(getLoginUserId(), saveVO, file));
    }

    @PutMapping("/update")
    @Operation(summary = "修改发票元数据", description = "只能修改本人采购申请下的发票；不接收文件与 fileUrl")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice:create')")
    public CommonResult<Boolean> updateInvoice(@Valid @RequestBody ProcurementInvoiceSaveVO updateReqVO) {
        invoiceService.updateInvoice(getLoginUserId(), updateReqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除发票")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice:delete')")
    public CommonResult<Boolean> deleteInvoice(@RequestParam("id") Long id) {
        invoiceService.deleteInvoice(getLoginUserId(), id);
        return success(true);
    }

    @GetMapping("/download")
    @Operation(summary = "下载发票", description = "仅申请人本人或拥有 foray:procurement:query 权限的审批/管理人员可下载")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice:query') or @ss.hasPermission('foray:procurement:create')")
    public ResponseEntity<byte[]> downloadInvoice(@RequestParam("id") Long id,
                                                  @RequestParam(value = "applicationId", required = false) Long applicationId) {
        boolean admin = securityFrameworkService.hasPermission("foray:procurement:query");
        // 带 applicationId 时做双键校验，防止把别人的发票 id 拼进自己的申请路径下
        byte[] content = applicationId != null
                ? invoiceService.getInvoiceContentByApplication(getLoginUserId(), applicationId, id, admin)
                : invoiceService.getInvoiceContent(getLoginUserId(), id, admin);
        ProcurementInvoiceDO invoice = invoiceService.getInvoice(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(invoice.getContentType()))
                // 文件名来自上传时原始名，必须清洗控制字符（CR/LF/引号），防止响应头注入
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(sanitizeFileName(invoice.getFileName()), StandardCharsets.UTF_8)
                        .build().toString())
                .body(content);
    }

    @GetMapping("/page")
    @Operation(summary = "获得发票分页", description = "无 query 权限时必须指定本人的采购申请编号")
    @PreAuthorize("@ss.hasPermission('foray:procurement:invoice:query') or @ss.hasPermission('foray:procurement:create')")
    public CommonResult<PageResult<ProcurementInvoiceRespVO>> getInvoicePage(
            @Valid ProcurementInvoicePageReqVO pageReqVO) {
        PageResult<ProcurementInvoiceDO> pageResult = invoiceService.getInvoicePage(pageReqVO, getLoginUserId(),
                securityFrameworkService.hasPermission("foray:procurement:query"));
        return success(BeanUtils.toBean(pageResult, ProcurementInvoiceRespVO.class));
    }

    /**
     * 清洗下载文件名：去掉控制字符与引号，空名回落为 invoice
     */
    public static String sanitizeFileName(String fileName) {
        if (fileName == null) {
            return "invoice";
        }
        String cleaned = fileName.replaceAll("[\\r\\n\"\u0000-\u001f\\u007f]", "").trim();
        return cleaned.isEmpty() ? "invoice" : cleaned;
    }

}