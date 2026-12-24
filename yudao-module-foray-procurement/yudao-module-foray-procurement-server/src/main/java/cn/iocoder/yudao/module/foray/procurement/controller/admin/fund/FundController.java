package cn.iocoder.yudao.module.foray.procurement.controller.admin.fund;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.service.fund.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - Foray 采购资金")
@RestController
@RequestMapping("/foray/procurement")
@Validated
public class FundController {

    @Resource private FundPurchaseService purchaseService;
    @Resource private FundRepaymentService repaymentService;
    @Resource private FundRefundService refundService;
    @Resource private FundLedgerService ledgerService;
    @Resource private FundReturnService returnService;
    @Resource private FundStatsService statsService;
    @Resource private FundAttachmentService attachmentService;

    @PostMapping("/purchase/register")
    @Operation(summary = "登记实际采购批次（含支付）")
    public CommonResult<Map<String, Object>> register(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                     @RequestBody Map<String, Object> body) {
        return success(purchaseService.register(key, body));
    }

    @GetMapping("/purchase/get")
    public CommonResult<Map<String, Object>> purchaseGet(@RequestParam("id") Long id) {
        return success(purchaseService.get(id));
    }

    @GetMapping("/purchase/page")
    public CommonResult<PageResult<Map<String, Object>>> purchasePage(@RequestParam(value = "applicationId", required = false) Long applicationId,
                                                                      @RequestParam(value = "purchaserUserId", required = false) Long purchaserUserId,
                                                                      @RequestParam(value = "status", required = false) String status,
                                                                      @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                      @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(purchaseService.page(applicationId, purchaserUserId, status, pageNo, pageSize));
    }

    @PostMapping("/purchase/cancel")
    public CommonResult<Map<String, Object>> purchaseCancel(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                            @RequestBody Map<String, Object> body) {
        return success(purchaseService.cancel(key, body));
    }

    @PostMapping("/purchaser/designation")
    public CommonResult<Map<String, Object>> designate(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                       @RequestBody Map<String, Object> body) {
        return success(purchaseService.designate(key, body));
    }

    @PostMapping("/purchaser/designation/revoke")
    public CommonResult<Map<String, Object>> revoke(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                    @RequestBody Map<String, Object> body) {
        return success(purchaseService.revoke(key, body));
    }

    @GetMapping("/purchaser/designation/list")
    public CommonResult<Map<String, Object>> designationList(@RequestParam("applicationId") Long applicationId) {
        return success(purchaseService.designationList(applicationId));
    }

    @PostMapping("/repayment/create")
    public CommonResult<Map<String, Object>> repaymentCreate(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                             @RequestBody Map<String, Object> body) {
        return success(repaymentService.create(key, body));
    }

    @GetMapping("/repayment/get")
    public CommonResult<Map<String, Object>> repaymentGet(@RequestParam("id") Long id) {
        return success(repaymentService.getVO(id));
    }

    @GetMapping("/repayment/page")
    public CommonResult<PageResult<Map<String, Object>>> repaymentPage(@RequestParam(value = "payerUserId", required = false) Long payerUserId,
                                                                      @RequestParam(value = "handlerUserId", required = false) Long handlerUserId,
                                                                      @RequestParam(value = "status", required = false) String status,
                                                                      @RequestParam(value = "keyword", required = false) String keyword,
                                                                      @RequestParam(value = "startDate", required = false) String startDate,
                                                                      @RequestParam(value = "endDate", required = false) String endDate,
                                                                      @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                      @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(repaymentService.page(payerUserId, handlerUserId, status, keyword, startDate, endDate, pageNo, pageSize));
    }

    @PostMapping("/repayment/confirm")
    public CommonResult<Map<String, Object>> repaymentConfirm(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                              @RequestBody Map<String, Object> body) {
        return success(repaymentService.confirm(key, body));
    }

    @PostMapping("/repayment/object")
    public CommonResult<Map<String, Object>> repaymentObject(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                             @RequestBody Map<String, Object> body) {
        return success(repaymentService.object(key, body));
    }

    @PostMapping("/repayment/objection/withdraw")
    public CommonResult<Map<String, Object>> repaymentWithdraw(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                               @RequestBody Map<String, Object> body) {
        return success(repaymentService.withdraw(key, body));
    }

    @PostMapping("/repayment/void")
    public CommonResult<Map<String, Object>> repaymentVoid(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                           @RequestBody Map<String, Object> body) {
        return success(repaymentService.voidRepayment(key, body));
    }

    @PostMapping("/refund/create")
    public CommonResult<Map<String, Object>> refundCreate(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                          @RequestBody Map<String, Object> body) {
        return success(refundService.createRefund(withKey(body, key)));
    }

    @GetMapping("/refund/get")
    public CommonResult<Map<String, Object>> refundGet(@RequestParam("id") Long id) {
        return success(refundService.getRefundVO(id));
    }

    @GetMapping("/refund/page")
    public CommonResult<PageResult<Map<String, Object>>> refundPage(@RequestParam Map<String, String> params,
                                                                    @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                    @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(refundService.refundPage(q(params), pageNo, pageSize));
    }

    @GetMapping("/reconciliation/page")
    public CommonResult<PageResult<Map<String, Object>>> reconcilePage(@RequestParam Map<String, String> params,
                                                                      @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                      @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(refundService.reconcilePage(q(params), pageNo, pageSize));
    }

    @PostMapping("/reconcile/resolve")
    public CommonResult<Map<String, Object>> reconcileResolve(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                              @RequestBody Map<String, Object> body) {
        return success(refundService.resolve(withKey(body, key)));
    }

    @GetMapping("/reconcile/check")
    public CommonResult<Map<String, Object>> reconcileCheck(@RequestParam("applicationId") Long applicationId) {
        return success(refundService.check(applicationId));
    }

    @GetMapping("/ledger/page")
    public CommonResult<PageResult<Map<String, Object>>> ledgerPage(@RequestParam Map<String, String> params,
                                                                    @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                    @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(ledgerService.page(q(params), pageNo, pageSize));
    }

    @PostMapping("/ledger/reverse")
    public CommonResult<Map<String, Object>> ledgerReverse(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                           @RequestBody Map<String, Object> body) {
        return success(ledgerService.reverse(withKey(body, key)));
    }

    @PostMapping("/receivable/return/create")
    public CommonResult<Map<String, Object>> returnCreate(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                          @RequestBody Map<String, Object> body) {
        return success(returnService.create(withKey(body, key)));
    }

    @GetMapping("/receivable/return/get")
    public CommonResult<Map<String, Object>> returnGet(@RequestParam("id") Long id) {
        return success(returnService.getVO(id));
    }

    @PostMapping("/receivable/return/confirm")
    public CommonResult<Map<String, Object>> returnConfirm(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                           @RequestBody(required = false) Map<String, Object> body) {
        Long id = body == null ? null : (body.get("returnId") != null ? lng(body.get("returnId")) : lng(body.get("id")));
        return success(returnService.confirm(id, withKey(body == null ? new LinkedHashMap<>() : body, key)));
    }

    @PostMapping("/receivable/return/void")
    public CommonResult<Map<String, Object>> returnVoid(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                        @RequestBody(required = false) Map<String, Object> body) {
        Long id = body == null ? null : (body.get("returnId") != null ? lng(body.get("returnId")) : lng(body.get("id")));
        return success(returnService.voidReturn(id, withKey(body == null ? new LinkedHashMap<>() : body, key)));
    }

    @GetMapping("/receivable/return/my-page")
    public CommonResult<PageResult<Map<String, Object>>> returnMyPage(@RequestParam Map<String, String> params,
                                                                      @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                      @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(returnService.myPage(q(params), pageNo, pageSize));
    }

    @GetMapping("/receivable/return/page")
    public CommonResult<PageResult<Map<String, Object>>> returnPage(@RequestParam Map<String, String> params,
                                                                    @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                    @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(returnService.page(q(params), pageNo, pageSize));
    }

    @GetMapping("/advance/my-summary")
    public CommonResult<Map<String, Object>> mySummary() {
        return success(statsService.mySummary());
    }

    @GetMapping("/advance/my-page")
    public CommonResult<PageResult<Map<String, Object>>> myPage(@RequestParam Map<String, String> params,
                                                                @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(statsService.myPage(q(params), pageNo, pageSize));
    }

    @GetMapping("/advance/my-export")
    public ResponseEntity<byte[]> myExport(@RequestParam Map<String, String> params) {
        return csv("advance-my.csv", statsService.myExport(q(params)));
    }

    @GetMapping("/advance/get")
    public CommonResult<Map<String, Object>> advanceGet(@RequestParam("paymentId") Long paymentId) {
        return success(statsService.advanceGet(paymentId));
    }

    @GetMapping("/advance/page")
    public CommonResult<PageResult<Map<String, Object>>> advancePage(@RequestParam Map<String, String> params,
                                                                     @RequestParam(value = "pageNo", required = false, defaultValue = "1") Integer pageNo,
                                                                     @RequestParam(value = "pageSize", required = false, defaultValue = "10") Integer pageSize) {
        return success(statsService.advancePage(q(params), pageNo, pageSize));
    }

    @GetMapping("/advance/export")
    public ResponseEntity<byte[]> advanceExport(@RequestParam Map<String, String> params) {
        return csv("advances.csv", statsService.advanceExport(q(params)));
    }

    @GetMapping("/stats/summary")
    public CommonResult<Map<String, Object>> statsSummary(@RequestParam Map<String, String> params) {
        return success(statsService.summary(q(params)));
    }

    @GetMapping("/stats/trend")
    public CommonResult<java.util.List<Map<String, Object>>> statsTrend(@RequestParam Map<String, String> params) {
        return success(statsService.trend(q(params)));
    }

    @GetMapping("/stats/breakdown")
    public CommonResult<java.util.List<Map<String, Object>>> statsBreakdown(@RequestParam Map<String, String> params) {
        return success(statsService.breakdown(q(params)));
    }

    @GetMapping("/stats/aging")
    public CommonResult<java.util.List<Map<String, Object>>> statsAging(@RequestParam Map<String, String> params) {
        return success(statsService.aging(q(params)));
    }

    @GetMapping("/stats/export")
    public ResponseEntity<byte[]> statsExport(@RequestParam Map<String, String> params) {
        return csv("finance-stats.csv", statsService.statsExport(q(params)));
    }

    @PostMapping("/attachment/upload")
    public CommonResult<Map<String, Object>> upload(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                    @RequestParam(value = "applicationId", required = false) Long applicationId,
                                                    @RequestParam(value = "bizType", required = false) String bizType,
                                                    @RequestPart("file") MultipartFile file) {
        return success(attachmentService.upload(key, applicationId, bizType, file));
    }

    @GetMapping("/attachment/download")
    public ResponseEntity<byte[]> download(@RequestParam("id") Long id) {
        Map<String, Object> v = attachmentService.download(id);
        byte[] content = (byte[]) v.get("content");
        String fileName = String.valueOf(v.get("fileName"));
        MediaType mt = MediaType.APPLICATION_OCTET_STREAM;
        try { if (v.get("contentType") != null) mt = MediaType.parseMediaType(String.valueOf(v.get("contentType"))); } catch (Exception ignored) { }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mt);
        headers.setContentDisposition(ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(content);
    }

    private static Map<String, Object> q(Map<String, String> params) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (params != null) for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() != null && !e.getValue().isBlank()) m.put(e.getKey(), e.getValue());
        }
        return m;
    }

    private static Map<String, Object> withKey(Map<String, Object> body, String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (body != null) m.putAll(body);
        if (key != null && !key.isBlank()) m.put("idempotencyKey", key);
        return m;
    }

    private static Long lng(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        try { return Long.valueOf(String.valueOf(v).trim()); } catch (Exception e) { return null; }
    }

    private ResponseEntity<byte[]> csv(String name, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
