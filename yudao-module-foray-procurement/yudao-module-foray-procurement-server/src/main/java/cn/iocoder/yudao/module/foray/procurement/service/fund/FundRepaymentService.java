package cn.iocoder.yudao.module.foray.procurement.service.fund;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.system.api.notify.NotifyMessageSendApi;
import cn.iocoder.yudao.module.system.api.notify.dto.NotifySendSingleToUserReqDTO;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 归还登记 / 确认 / 异议 / 撤回 / 作废。
 */
@Service
public class FundRepaymentService {

    @Resource private FundSupport support;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundReconciliationMapper reconciliationMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private ProcurementApplicationMapper applicationMapper;
    @Resource private NotifyMessageSendApi notifyMessageSendApi;

    // ==================== 登记 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> create(String idemKey, Map<String, Object> body) {
        Map<String, Object> vo = support.execute("REPAYMENT_CREATE", idemKey, body, "REPAYMENT",
                this::getVO, r -> FundSupport.lng(r.get("id")), () -> doCreate(body));
        return vo;
    }

    private Map<String, Object> doCreate(Map<String, Object> body) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_REPAYMENT_CREATE);
        Long payerId = FundSupport.lng(body.get("payerUserId"));
        if (payerId == null) throw exception(FUND_PARAM_INVALID);
        AdminUserRespDTO payer = support.user(payerId);
        if (payer == null) throw exception(FUND_PAYER_NOT_EXISTS);
        if (!support.enabled(payer)) throw exception(FUND_REPAYMENT_PAYER_DISABLED);
        LocalDate repaymentDate = FundPurchaseService.parseDate(FundSupport.str(body.get("repaymentDate")));
        if (repaymentDate == null || repaymentDate.isAfter(LocalDate.now())) throw exception(FUND_PARAM_INVALID);
        BigDecimal totalAmount = FundSupport.dec(body.get("totalAmount"));
        if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_PAYMENT_AMOUNT_INVALID);
        totalAmount = FundSupport.scale(totalAmount);
        List<Map<String, Object>> items = FundSupport.maps(body.get("items"));
        if (items.isEmpty()) throw exception(FUND_REPAYMENT_ITEMS_EMPTY);

        // 去重，先锁申请再按 paymentId 升序锁支付
        Set<Long> seen = new HashSet<>();
        List<Long> paymentIds = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Long pid = FundSupport.lng(it.get("paymentId"));
            if (pid == null) throw exception(FUND_PARAM_INVALID);
            if (!seen.add(pid)) throw exception(FUND_REPAYMENT_ITEM_DUPLICATE);
            paymentIds.add(pid);
        }
        List<Long> appIds = new ArrayList<>();
        for (Long pid : paymentIds) {
            FundPaymentDO p = paymentMapper.selectByIdAndTenant(pid, support.loginTenantId());
            if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            appIds.add(p.getApplicationId());
        }
        appIds.stream().distinct().sorted().forEach(applicationMapper::selectByIdForUpdate);
        Map<Long, FundPaymentDO> payments = new LinkedHashMap<>();
        paymentIds.stream().sorted().forEach(pid -> payments.put(pid, paymentMapper.selectByIdForUpdate(pid, support.loginTenantId())));

        BigDecimal sum = BigDecimal.ZERO;
        List<ItemDraft> drafts = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Long pid = FundSupport.lng(it.get("paymentId"));
            BigDecimal amount = FundSupport.dec(it.get("amount"));
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.scale() > 2) {
                throw exception(FUND_PAYMENT_AMOUNT_INVALID);
            }
            amount = FundSupport.scale(amount);
            FundPaymentDO p = payments.get(pid);
            if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            if (!FundConstants.SOURCE_PERSONAL.equals(p.getSourceType())) {
                throw exception(FUND_REPAYMENT_PAYMENT_NOT_PERSONAL);
            }
            if (!Objects.equals(p.getPayerUserId(), payerId)) {
                throw exception(FUND_REPAYMENT_PAYER_MISMATCH);
            }
            BigDecimal eff = FundSupport.nz(p.getAmount()).subtract(FundSupport.nz(p.getReversedAmount()));
            if (eff.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_REPAYMENT_EXCEEDS_AVAILABLE);
            BigDecimal rf = FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(pid, support.loginTenantId()));
            BigDecimal c = FundSupport.nz(queryMapper.sumConfirmedByPayment(pid, support.loginTenantId()));
            // A1 §4.0：U=max(0,net−C)，F=Σ open_i，可登记归还金额 available=max(0,U−F)，
            // 必须扣除在途归还占用，避免两笔并发登记把 F 推高到超过 U（造成 F>U 的凭空冲突）。
            BigDecimal u = FundSupport.maxZero(eff.subtract(rf).subtract(c));
            BigDecimal f = FundSupport.nz(queryMapper.sumOpenByPayment(pid, support.loginTenantId()));
            BigDecimal available = FundSupport.maxZero(u.subtract(f));
            if (amount.compareTo(available) > 0) throw exception(FUND_REPAYMENT_EXCEEDS_AVAILABLE);
            sum = sum.add(amount);
            drafts.add(new ItemDraft(p, amount));
        }
        if (sum.compareTo(totalAmount) != 0) throw exception(FUND_REPAYMENT_TOTAL_MISMATCH);

        FundRepaymentDO h = FundRepaymentDO.builder()
                .tenantId(support.loginTenantId())
                .repaymentNo("TMP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24))
                .payerUserId(payerId).payerName(support.displayName(payer))
                .handlerUserId(uid).handlerName(support.loginName())
                .repaymentDate(repaymentDate).totalAmount(totalAmount)
                .status(FundConstants.PENDING_CONFIRM).remark(FundSupport.str(body.get("remark")))
                .build();
        repaymentMapper.insert(h);
        h.setRepaymentNo("RP" + repaymentDate.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + String.format("%06d", h.getId()));
        repaymentMapper.updateById(h);
        for (ItemDraft d : drafts) {
            FundRepaymentItemDO item = FundRepaymentItemDO.builder()
                    .tenantId(support.loginTenantId())
                    .repaymentId(h.getId()).paymentId(d.payment.getId())
                    .applicationId(d.payment.getApplicationId()).purchaseId(d.payment.getPurchaseId())
                    .amount(d.amount).confirmedAmount(BigDecimal.ZERO).reversedAmount(BigDecimal.ZERO).voidedAmount(BigDecimal.ZERO)
                    .build();
            repaymentItemMapper.insert(item);
            support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_REPAYMENT_REGISTERED)
                    .applicationId(d.payment.getApplicationId()).purchaseId(d.payment.getPurchaseId())
                    .paymentId(d.payment.getId()).repaymentId(h.getId()).repaymentItemId(item.getId())
                    .amount(d.amount).reason("归还登记"));
        }
        support.linkVouchers(FundSupport.longs(body.get("voucherFileIds")), FundConstants.VOUCHER_REPAYMENT, h.getId(), null);
        sendNotify(h);
        return getVO(h.getId());
    }

    private static class ItemDraft {
        final FundPaymentDO payment; final BigDecimal amount;
        ItemDraft(FundPaymentDO payment, BigDecimal amount) { this.payment = payment; this.amount = amount; }
    }

    private void sendNotify(FundRepaymentDO h) {
        Runnable task = () -> sendNotifyNow(h);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { task.run(); }
                    });
        } else {
            task.run();
        }
    }

    private void sendNotifyNow(FundRepaymentDO h) {
        try {
            NotifySendSingleToUserReqDTO req = new NotifySendSingleToUserReqDTO();
            req.setUserId(h.getPayerUserId());
            req.setTemplateCode("foray_finance_repayment_confirm");
            Map<String, Object> params = new HashMap<>();
            params.put("amount", FundSupport.money(h.getTotalAmount()));
            params.put("repaymentDate", h.getRepaymentDate().toString());
            params.put("repaymentId", h.getId());
            req.setTemplateParams(params);
            req.setCategory("TODO");
            req.setBusinessType("FINANCE_REPAYMENT");
            req.setBusinessId(String.valueOf(h.getId()));
            notifyMessageSendApi.sendSingleMessageToAdmin(req);
        } catch (Exception e) {
            // 通知失败不回滚资金登记
        }
    }

    // ==================== 查询 ====================

    public Map<String, Object> get(Long id) {
        FundRepaymentDO h = repaymentMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (h == null) throw exception(FUND_REPAYMENT_NOT_EXISTS);
        Long uid = support.loginUserId();
        boolean all = support.allFinance(uid);
        if (!all && !Objects.equals(h.getPayerUserId(), uid) && !Objects.equals(h.getHandlerUserId(), uid)) {
            throw new AccessDeniedException("无权查看该归还登记");
        }
        return getVO(id);
    }

    public Map<String, Object> getVO(Long id) {
        FundRepaymentDO h = repaymentMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (h == null) throw exception(FUND_REPAYMENT_NOT_EXISTS);
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                        .eq(FundRepaymentItemDO::getRepaymentId, id).orderByAsc(FundRepaymentItemDO::getId));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("repaymentId", h.getId());
        m.put("id", h.getId());
        m.put("repaymentNo", h.getRepaymentNo());
        m.put("payerUserId", h.getPayerUserId());
        m.put("payerName", h.getPayerName());
        m.put("handlerUserId", h.getHandlerUserId());
        m.put("handlerName", h.getHandlerName());
        m.put("repaymentDate", h.getRepaymentDate() == null ? null : h.getRepaymentDate().toString());
        m.put("totalAmount", FundSupport.money(h.getTotalAmount()));
        m.put("status", h.getStatus());
        Map<Long, Map<Long, BigDecimal>> conflictsByPayment = new HashMap<>();
        for (FundRepaymentItemDO it : items) {
            Long pid = it.getPaymentId();
            if (pid != null && !conflictsByPayment.containsKey(pid)) conflictsByPayment.put(pid, conflictsForPayment(pid));
        }
        m.put("items", items.stream().map(it -> itemVO(h, it, conflictsByPayment)).collect(Collectors.toList()));
        m.put("voucherFileIds", support.voucherIdsOf(FundConstants.VOUCHER_REPAYMENT, id));
        m.put("remark", h.getRemark());
        m.put("createTime", FundPurchaseService.time(h.getCreateTime()));
        m.put("history", history(id));
        return m;
    }

    /** payment 级冲突 D 按 A1 §4.1 FIFO 分摊到各 item（只读，供 VO 展示）。 */
    private Map<Long, BigDecimal> conflictsForPayment(Long paymentId) {
        FundPaymentDO pay = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
        if (pay == null) return Collections.emptyMap();
        BigDecimal eff = FundSupport.maxZero(FundSupport.nz(pay.getAmount()).subtract(FundSupport.nz(pay.getReversedAmount())));
        BigDecimal rf = FundSupport.maxZero(FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(paymentId, support.loginTenantId())));
        BigDecimal net = FundSupport.maxZero(eff.subtract(rf));
        BigDecimal c = FundSupport.maxZero(FundSupport.nz(queryMapper.sumConfirmedByPayment(paymentId, support.loginTenantId())));
        BigDecimal u = FundSupport.maxZero(net.subtract(c));
        BigDecimal f = FundSupport.maxZero(FundSupport.nz(queryMapper.sumOpenByPayment(paymentId, support.loginTenantId())));
        BigDecimal d = FundSupport.maxZero(f.subtract(u));
        if (d.compareTo(BigDecimal.ZERO) <= 0) return Collections.emptyMap();
        List<FundRepaymentItemDO> all = repaymentItemMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                        .eq(FundRepaymentItemDO::getPaymentId, paymentId)
                        .orderByAsc(FundRepaymentItemDO::getRepaymentId).orderByAsc(FundRepaymentItemDO::getId));
        return FundConflicts.conflictsByItem(all, d);
    }

    private Map<String, Object> itemVO(FundRepaymentDO h, FundRepaymentItemDO it,
                                       Map<Long, Map<Long, BigDecimal>> conflictsByPayment) {
        ProcurementApplicationDO app = applicationMapper.selectById(it.getApplicationId());
        BigDecimal confirmed = FundSupport.scale(FundSupport.nz(it.getConfirmedAmount()));
        BigDecimal reversed = FundSupport.scale(FundSupport.nz(it.getReversedAmount()));
        BigDecimal voided = FundSupport.scale(FundSupport.nz(it.getVoidedAmount()));
        BigDecimal effConfirmed = FundSupport.maxZero(confirmed.subtract(reversed));
        BigDecimal open = FundConflicts.openOf(it);
        // A1 §4.3：conflict_i 按 §4.1 FIFO 由 payment 级 D 与 open 序列计算；pending_i = open_i - conflict_i
        BigDecimal conflict = conflictsByPayment.getOrDefault(it.getPaymentId(), Collections.emptyMap())
                .getOrDefault(it.getId(), BigDecimal.ZERO);
        conflict = conflict.min(open);
        BigDecimal pending = FundSupport.maxZero(open.subtract(conflict));
        boolean objected = FundConstants.OBJECTED.equals(h.getStatus());
        BigDecimal disputed = objected && open.compareTo(BigDecimal.ZERO) > 0 ? pending : BigDecimal.ZERO;
        String st;
        if (effConfirmed.compareTo(FundSupport.nz(it.getAmount())) == 0) st = "CONFIRMED";
        else if (FundConstants.VOIDED.equals(h.getStatus())) st = "VOIDED";
        else if (effConfirmed.compareTo(BigDecimal.ZERO) > 0) st = "PARTIAL_CONFIRM";
        else if (objected) st = "OBJECTED";
        else st = "PENDING_CONFIRM";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("itemId", it.getId());
        m.put("repaymentId", it.getRepaymentId());
        m.put("paymentId", it.getPaymentId());
        m.put("applicationId", it.getApplicationId());
        m.put("applicationNo", app == null ? null : app.getApplicationNo());
        m.put("materialSummary", "-");
        m.put("amount", FundSupport.money(it.getAmount()));
        m.put("confirmedAmount", FundSupport.money(effConfirmed));
        m.put("disputedAmount", FundSupport.money(disputed));
        m.put("conflictAmount", FundSupport.money(conflict));
        m.put("status", st);
        m.put("purchaseId", it.getPurchaseId());
        return m;
    }

    private List<Map<String, Object>> history(Long repaymentId) {
        List<FundLedgerDO> rows = ledgerOfRepayment(repaymentId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (FundLedgerDO l : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("action", l.getBizType());
            m.put("operatorId", l.getOperatorId());
            m.put("operatorName", l.getOperatorName());
            m.put("operateTime", FundPurchaseService.time(l.getOperateTime()));
            m.put("amount", FundSupport.money(l.getAmount()));
            m.put("reason", l.getReason());
            m.put("voucherFileIds", support.voucherIds(l.getVoucherIds()));
            m.put("result", l.getResult());
            out.add(m);
        }
        return out;
    }

    @Resource private FundLedgerMapper ledgerMapper;

    private List<FundLedgerDO> ledgerOfRepayment(Long repaymentId) {
        return ledgerMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundLedgerDO>().eq(FundLedgerDO::getTenantId, support.loginTenantId())
                .eq(FundLedgerDO::getRepaymentId, repaymentId).orderByAsc(FundLedgerDO::getId));
    }

    public PageResult<Map<String, Object>> page(Long payerUserId, Long handlerUserId, String status, String keyword,
                                                String startDate, String endDate, Integer pageNo, Integer pageSize) {
        Long uid = support.loginUserId();
        boolean all = support.allFinance(uid);
        boolean handler = support.handler(uid);
        // 页面筛选值与归还单存储枚举区分，避免依赖数据库排序规则。
        if ("pending_confirm".equals(status)) status = FundConstants.PENDING_CONFIRM;
        if ("objected".equals(status)) status = FundConstants.OBJECTED;
        List<FundRepaymentDO> list = repaymentMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentDO>().eq(FundRepaymentDO::getTenantId, support.loginTenantId())
                        .eq(payerUserId != null, FundRepaymentDO::getPayerUserId, payerUserId)
                        .eq(handlerUserId != null, FundRepaymentDO::getHandlerUserId, handlerUserId)
                        .eq(status != null && !status.isBlank(), FundRepaymentDO::getStatus, status)
                        .orderByDesc(FundRepaymentDO::getRepaymentDate).orderByDesc(FundRepaymentDO::getId));
        if (!all) {
            if (handler) {
                // AUD-14：经办可见“自己是经办”或“自己是付款人”的归还单（并集），不得漏掉本人作为付款人的记录
                list = list.stream().filter(r -> Objects.equals(r.getHandlerUserId(), uid)
                        || Objects.equals(r.getPayerUserId(), uid)).collect(Collectors.toList());
            } else {
                list = list.stream().filter(r -> Objects.equals(r.getPayerUserId(), uid)).collect(Collectors.toList());
            }
        }
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            list = list.stream().filter(r -> (r.getRepaymentNo() != null && r.getRepaymentNo().contains(k))
                    || (r.getPayerName() != null && r.getPayerName().contains(k))).collect(Collectors.toList());
        }
        LocalDate from = FundPurchaseService.parseDate(startDate);
        LocalDate to = FundPurchaseService.parseDate(endDate);
        if (from != null) list = list.stream().filter(r -> !r.getRepaymentDate().isBefore(from)).collect(Collectors.toList());
        if (to != null) list = list.stream().filter(r -> !r.getRepaymentDate().isAfter(to)).collect(Collectors.toList());
        int p = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int sz = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 1000);
        List<Map<String, Object>> rows = list.stream().map(r -> getVO(r.getId())).collect(Collectors.toList());
        int offset = Math.min(rows.size(), (p - 1) * sz);
        return new PageResult<>(rows.subList(offset, Math.min(rows.size(), offset + sz)), (long) rows.size());
    }

    // ==================== 本人确认 / 异议 / 撤回 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> confirm(String idemKey, Map<String, Object> body) {
        return support.execute("REPAYMENT_CONFIRM", idemKey, body, "REPAYMENT",
                this::getVO, r -> FundSupport.lng(r.get("id")), () -> {
                    Long uid = support.loginUserId();
                    Long rid = FundSupport.lng(body.get("repaymentId"));
                    Map<Long, FundPaymentDO> lockedPayments = lockApplicationAndPayments(rid);
                    FundRepaymentDO h = lockRepayment(rid);
                    if (!Objects.equals(h.getPayerUserId(), uid)) throw new AccessDeniedException("仅付款人本人可确认");
                    if (FundConstants.OBJECTED.equals(h.getStatus())) throw exception(FUND_REPAYMENT_STATUS_CONFLICT);
                    if (FundConstants.VOIDED.equals(h.getStatus())) throw exception(FUND_REPAYMENT_VOIDED);
                    List<FundRepaymentItemDO> items = lockItems(rid);
                    // A1 §4.3：confirmable_i = open_i - conflict_i；conflict_i 按 §4.1 FIFO 由 payment 级 D=max(0,F-U) 分摊。
                    // payment 已加锁，此处读全部 repayment_item（其他写路径均先锁 payment，不会并发改动）。
                    Map<Long, Map<Long, BigDecimal>> conflictsByPayment = new HashMap<>();
                    for (FundRepaymentItemDO it : items) {
                        Long pid = it.getPaymentId();
                        if (pid == null || conflictsByPayment.containsKey(pid)) continue;
                        FundPaymentDO p = lockedPayments.get(pid);
                        if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
                        BigDecimal eff = FundSupport.maxZero(FundSupport.nz(p.getAmount()).subtract(FundSupport.nz(p.getReversedAmount())));
                        BigDecimal rf = FundSupport.maxZero(FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(pid, support.loginTenantId())));
                        BigDecimal net = FundSupport.maxZero(eff.subtract(rf));
                        BigDecimal c = FundSupport.maxZero(FundSupport.nz(queryMapper.sumConfirmedByPayment(pid, support.loginTenantId())));
                        BigDecimal u = FundSupport.maxZero(net.subtract(c));
                        BigDecimal f = FundSupport.maxZero(FundSupport.nz(queryMapper.sumOpenByPayment(pid, support.loginTenantId())));
                        BigDecimal d = FundSupport.maxZero(f.subtract(u));
                        if (d.compareTo(BigDecimal.ZERO) <= 0) {
                            conflictsByPayment.put(pid, Collections.emptyMap());
                            continue;
                        }
                        List<FundRepaymentItemDO> all = repaymentItemMapper.selectList(
                                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                                        .eq(FundRepaymentItemDO::getPaymentId, pid)
                                        .orderByAsc(FundRepaymentItemDO::getRepaymentId).orderByAsc(FundRepaymentItemDO::getId));
                        conflictsByPayment.put(pid, FundConflicts.conflictsByItem(all, d));
                    }
                    BigDecimal totalConfirm = BigDecimal.ZERO;
                    for (FundRepaymentItemDO it : items) {
                        BigDecimal open = FundConflicts.openOf(it);
                        BigDecimal conflict = conflictsByPayment.getOrDefault(it.getPaymentId(), Collections.emptyMap())
                                .getOrDefault(it.getId(), BigDecimal.ZERO).min(open);
                        BigDecimal can = FundSupport.maxZero(open.subtract(conflict));
                        if (can.compareTo(BigDecimal.ZERO) <= 0) continue;
                        BigDecimal confirmed = FundSupport.nz(it.getConfirmedAmount());
                        it.setConfirmedAmount(confirmed.add(can));
                        repaymentItemMapper.updateById(it);
                        totalConfirm = totalConfirm.add(can);
                        support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_REPAYMENT_CONFIRMED)
                                .applicationId(it.getApplicationId()).purchaseId(it.getPurchaseId())
                                .paymentId(it.getPaymentId()).repaymentId(rid).repaymentItemId(it.getId())
                                .amount(can).reason("付款人确认到账"));
                    }
                    if (totalConfirm.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_REPAYMENT_NO_CONFIRMABLE);
                    BigDecimal remaining = FundSupport.nz(queryMapper.sumOpenByRepayment(rid, support.loginTenantId()));
                    h.setStatus(remaining.compareTo(BigDecimal.ZERO) <= 0 ? FundConstants.CONFIRMED : FundConstants.PARTIAL_CONFIRM);
                    repaymentMapper.updateById(h);
                    return getVO(rid);
                });
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> object(String idemKey, Map<String, Object> body) {
        return support.execute("REPAYMENT_OBJECT", idemKey, body, "REPAYMENT",
                this::getVO, r -> FundSupport.lng(r.get("id")), () -> {
                    Long uid = support.loginUserId();
                    Long rid = FundSupport.lng(body.get("repaymentId"));
                    String reason = FundSupport.str(body.get("reason"));
                    if (reason == null || reason.isBlank()) throw exception(FUND_PARAM_INVALID);
                    lockApplicationAndPayments(rid);
                    FundRepaymentDO h = lockRepayment(rid);
                    lockItems(rid);
                    if (!Objects.equals(h.getPayerUserId(), uid)) throw new AccessDeniedException("仅付款人本人可提出异议");
                    if (FundConstants.OBJECTED.equals(h.getStatus()) || FundConstants.VOIDED.equals(h.getStatus())
                            || FundConstants.CONFIRMED.equals(h.getStatus())) {
                        throw exception(FUND_REPAYMENT_STATUS_CONFLICT);
                    }
                    if (FundSupport.nz(queryMapper.sumOpenByRepayment(rid, support.loginTenantId())).compareTo(BigDecimal.ZERO) <= 0) {
                        throw exception(FUND_REPAYMENT_NO_CONFIRMABLE);
                    }
                    h.setStatus(FundConstants.OBJECTED);
                    repaymentMapper.updateById(h);
                    support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_REPAYMENT_OBJECTED)
                            .repaymentId(rid).amount(BigDecimal.ZERO).reason(reason));
                    support.linkVouchers(FundSupport.longs(body.get("evidenceFileIds")), FundConstants.VOUCHER_REPAYMENT, rid, null);
                    return getVO(rid);
                });
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> withdraw(String idemKey, Map<String, Object> body) {
        return support.execute("REPAYMENT_OBJECTION_WITHDRAW", idemKey, body, "REPAYMENT",
                this::getVO, r -> FundSupport.lng(r.get("id")), () -> {
                    Long uid = support.loginUserId();
                    Long rid = FundSupport.lng(body.get("repaymentId"));
                    lockApplicationAndPayments(rid);
                    FundRepaymentDO h = lockRepayment(rid);
                    lockItems(rid);
                    if (!Objects.equals(h.getPayerUserId(), uid)) throw new AccessDeniedException("仅付款人本人可撤回异议");
                    if (!FundConstants.OBJECTED.equals(h.getStatus())) throw exception(FUND_REPAYMENT_STATUS_CONFLICT);
                    BigDecimal remaining = FundSupport.nz(queryMapper.sumOpenByRepayment(rid, support.loginTenantId()));
                    BigDecimal confirmed = FundSupport.nz(queryMapper.sumConfirmedByRepayment(rid, support.loginTenantId()));
                    h.setStatus(confirmed.compareTo(BigDecimal.ZERO) > 0 ? FundConstants.PARTIAL_CONFIRM : FundConstants.PENDING_CONFIRM);
                    repaymentMapper.updateById(h);
                    support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_REPAYMENT_OBJECTION_WITHDRAWN)
                            .repaymentId(rid).amount(BigDecimal.ZERO).reason(FundSupport.str(body.get("reason"))));
                    return getVO(rid);
                });
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> voidRepayment(String idemKey, Map<String, Object> body) {
        return support.execute("REPAYMENT_VOID", idemKey, body, "REPAYMENT",
                this::getVO, r -> FundSupport.lng(r.get("id")), () -> {
                    support.requirePerm(FundConstants.PERM_REPAYMENT_VOID);
                    Long uid = support.loginUserId();
                    Long rid = FundSupport.lng(body.get("repaymentId"));
                    String reason = FundSupport.str(body.get("reason"));
                    if (reason == null || reason.isBlank()) throw exception(FUND_PARAM_INVALID);
                    lockApplicationAndPayments(rid);
                    FundRepaymentDO h = lockRepayment(rid);
                    if (FundConstants.VOIDED.equals(h.getStatus()) || FundConstants.CONFIRMED.equals(h.getStatus())
                            || FundConstants.PENDING_CONFIRM.equals(h.getStatus()) == false
                            && FundConstants.PARTIAL_CONFIRM.equals(h.getStatus()) == false
                            && FundConstants.OBJECTED.equals(h.getStatus()) == false) {
                        throw exception(FUND_REPAYMENT_STATUS_CONFLICT);
                    }
                    List<FundRepaymentItemDO> items = lockItems(rid);
                    BigDecimal totalOpen = BigDecimal.ZERO;
                    for (FundRepaymentItemDO it : items) {
                        BigDecimal open = FundSupport.maxZero(FundSupport.nz(it.getAmount())
                                .subtract(FundSupport.nz(it.getConfirmedAmount()))
                                .add(FundSupport.nz(it.getReversedAmount()))
                                .subtract(FundSupport.nz(it.getVoidedAmount())));
                        if (open.compareTo(BigDecimal.ZERO) <= 0) continue;
                        it.setVoidedAmount(FundSupport.nz(it.getVoidedAmount()).add(open));
                        repaymentItemMapper.updateById(it);
                        totalOpen = totalOpen.add(open);
                        support.appendLedger(FundLedgerDO.builder().bizType(FundConstants.BIZ_REPAYMENT_VOIDED)
                                .applicationId(it.getApplicationId()).purchaseId(it.getPurchaseId())
                                .paymentId(it.getPaymentId()).repaymentId(rid).repaymentItemId(it.getId())
                                .amount(open).reason(reason));
                    }
                    if (totalOpen.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_REPAYMENT_NO_OPEN_AMOUNT);
                    h.setStatus(FundConstants.VOIDED);
                    repaymentMapper.updateById(h);
                    // 自动解决该 header 的 OPEN 退款冲突
                    List<FundReconciliationDO> conflicts = reconciliationMapper.selectList(
                            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId())
                                    .eq(FundReconciliationDO::getRepaymentId, rid)
                                    .eq(FundReconciliationDO::getStatus, FundConstants.RECONCILE_OPEN)
                                    .eq(FundReconciliationDO::getType, FundConstants.REFUND_CONFLICT));
                    for (FundReconciliationDO c : conflicts) {
                        c.setStatus(FundConstants.RECONCILE_CANCELLED);
                        c.setResolution("CANCEL");
                        c.setResolutionReason("归还作废自动解决");
                        c.setResolvedBy(uid);
                        c.setResolvedByName(support.loginName());
                        c.setResolveTime(LocalDateTime.now());
                        reconciliationMapper.updateById(c);
                    }
                    return getVO(rid);
                });
    }

    /** 锁序：application(id ASC) → payment(id ASC)；返回已加锁支付（按 paymentId 升序）。 */
    private Map<Long, FundPaymentDO> lockApplicationAndPayments(Long rid) {
        if (rid == null) throw exception(FUND_PARAM_INVALID);
        List<FundRepaymentItemDO> raw = repaymentItemMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                        .eq(FundRepaymentItemDO::getRepaymentId, rid));
        SortedSet<Long> paymentIds = new TreeSet<>();
        for (FundRepaymentItemDO it : raw) if (it.getPaymentId() != null) paymentIds.add(it.getPaymentId());
        SortedSet<Long> appIds = new TreeSet<>();
        for (Long pid : paymentIds) {
            FundPaymentDO p = paymentMapper.selectByIdAndTenant(pid, support.loginTenantId());
            if (p != null && p.getApplicationId() != null) appIds.add(p.getApplicationId());
        }
        for (Long appId : appIds) applicationMapper.selectByIdForUpdate(appId);
        Map<Long, FundPaymentDO> payments = new LinkedHashMap<>();
        for (Long pid : paymentIds) {
            FundPaymentDO lp = paymentMapper.selectByIdForUpdate(pid, support.loginTenantId());
            if (lp != null) payments.put(pid, lp);
        }
        return payments;
    }

    private FundRepaymentDO lockRepayment(Long rid) {
        if (rid == null) throw exception(FUND_PARAM_INVALID);
        FundRepaymentDO h = repaymentMapper.selectByIdForUpdate(rid, support.loginTenantId());
        if (h == null) throw exception(FUND_REPAYMENT_NOT_EXISTS);
        return h;
    }

    private List<FundRepaymentItemDO> lockItems(Long rid) {
        return repaymentItemMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                .eq(FundRepaymentItemDO::getRepaymentId, rid).orderByAsc(FundRepaymentItemDO::getPaymentId)
                .last("FOR UPDATE"));
    }
}
